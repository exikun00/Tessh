package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Factory creating plain TCP (`spice://`) or TLS (`spice+tls://`) sockets for [PureKotlinSpiceClient].
 * Injectable so unit tests can intercept or customize transport connections.
 */
fun interface SpiceSocketFactory {
    @Throws(IOException::class)
    fun createSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket
}

/**
 * Default TCP / TLS socket factory. For `spice+tls://`, negotiates TLS 1.2 / 1.3 and accepts
 * self-signed hypervisor certificates (standard on Proxmox VE and libvirt SPICE endpoints,
 * including connections forwarded over an SSH loopback tunnel).
 */
object DefaultSpiceSocketFactory : SpiceSocketFactory {

    private val permissiveSslContext: SSLContext by lazy {
        val trustAll = arrayOf<javax.net.ssl.TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }
    }

    @Throws(IOException::class)
    override fun createSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket {
        val tcpSocket = Socket().apply {
            tcpNoDelay = true
            connect(InetSocketAddress(host, port), timeoutMs)
        }
        if (!useTls) {
            return tcpSocket
        }
        return try {
            val sslSocket = permissiveSslContext.socketFactory.createSocket(
                tcpSocket,
                host,
                port,
                true
            ) as SSLSocket
            val preferredProtocols = sslSocket.supportedProtocols.filter {
                it == "TLSv1.3" || it == "TLSv1.2"
            }
            if (preferredProtocols.isNotEmpty()) {
                sslSocket.enabledProtocols = preferredProtocols.toTypedArray()
            }
            sslSocket.soTimeout = timeoutMs
            sslSocket.startHandshake()
            sslSocket
        } catch (e: IOException) {
            runCatching { tcpSocket.close() }
            throw e
        }
    }
}

/**
 * Pure-Kotlin SPICE v2 (`REDQ`) remote display client requiring zero native `.so` binaries.
 *
 * Supports both `spice://` (plain TCP) and `spice+tls://` (TLS 1.2/1.3, including hypervisor
 * self-signed certificates), implementing:
 * - **Main channel (1)**: RSA-OAEP auth, `MAIN_INIT`, `MOUSE_MODE_REQUEST(CLIENT)`,
 *   `ATTACH_CHANNELS`, `CHANNELS_LIST`, `MAIN_NAME`, `SET_ACK`/`ACK`, `PING`/`PONG`, and
 *   `vdagent` UTF-8 clipboard.
 * - **Display channel (2)**: `DISPLAY_INIT`, `PREFERRED_COMPRESSION(OFF)`, surfaces, pixmap
 *   cache, BITMAP/LZ/QUIC/JPEG/MJPEG decoding, pause/resume throttling, and `requestFullUpdate`.
 * - **Inputs channel (3)**: PC/XT Set 1 `KEY_DOWN`/`KEY_UP`, `MOUSE_POSITION`/`MOUSE_MOTION`,
 *   `MOUSE_PRESS`/`MOUSE_RELEASE` (left/middle/right/scroll up/scroll down), and `SET_ACK`/`PING`.
 */
class PureKotlinSpiceClient(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val jpegDecoder: SpiceJpegDecoder = AndroidSpiceJpegDecoder,
    private val socketFactory: SpiceSocketFactory = DefaultSpiceSocketFactory
) : RemoteDisplaySession {

    override val protocol: ViewerProtocol = ViewerProtocol.SPICE

    private val connectedFlag = AtomicBoolean(false)
    override val isConnected: Boolean
        get() = connectedFlag.get()

    private val closedFlag = AtomicBoolean(false)
    private val disconnectNotified = AtomicBoolean(false)
    private val pausedFlag = AtomicBoolean(false)
    private val dirtyWhilePaused = AtomicBoolean(false)
    private val dirtyPendingEmit = AtomicBoolean(false)

    private val sessionScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val canvas = SpiceCanvas(jpegDecoder)
    private val canvasLock = Any()

    private var mainChannel: SpiceChannelConnection? = null
    private var displayChannel: SpiceChannelConnection? = null
    private var inputsChannel: SpiceChannelConnection? = null
    private var mainReaderJob: Job? = null
    private var displayReaderJob: Job? = null
    private var inputsReaderJob: Job? = null
    private var pendingFlushJob: Job? = null

    @Volatile
    private var lastFrameEmitNs: Long = 0L

    @Volatile
    private var primaryWidth: Int = 0

    @Volatile
    private var primaryHeight: Int = 0

    private var callbacks: RemoteDisplayCallbacks? = null
    private var autoSyncClipboard: Boolean = true

    @Volatile
    private var sessionId: Int = 0

    @Volatile
    private var desktopName: String = ""

    @Volatile
    private var currentMouseMode: Int = SpiceConstants.MOUSE_MODE_CLIENT

    @Volatile
    private var supportedMouseModes: Int = SpiceConstants.MOUSE_MODE_CLIENT

    @Volatile
    private var agentConnected: Boolean = false

    @Volatile
    private var agentUsesClipboardSelection: Boolean = false

    @Volatile
    private var agentSupportsByDemand: Boolean = false

    @Volatile
    private var lastClientClipboard: String = ""

    private val pointerLock = Any()
    private var lastButtonMask: Int = 0
    private var lastPointerX: Int = 0
    private var lastPointerY: Int = 0
    private var hasLastPointer: Boolean = false
    private var inFlightMotions: Int = 0
    private var lastMotionSentMs: Long = 0L
    private var hasPendingMotion: Boolean = false
    private var pendingMotionX: Int = 0
    private var pendingMotionY: Int = 0
    private var pendingMotionButtons: Int = 0

    override suspend fun connect(
        config: RemoteDisplayConfig,
        callbacks: RemoteDisplayCallbacks
    ): TesshResult<Unit> = withContext(ioDispatcher) {
        if (closedFlag.get()) {
            return@withContext TesshResult.Failure(TesshError.ViewerDisconnected)
        }

        this@PureKotlinSpiceClient.callbacks = callbacks
        this@PureKotlinSpiceClient.autoSyncClipboard = config.autoSyncClipboard
        this@PureKotlinSpiceClient.desktopName = config.host
        val timeoutMs = config.connectionTimeoutSec.coerceAtLeast(1) * 1000
        val passwordCopy = config.password?.copyOf()

        try {
            // 1. Connect & authenticate Main channel
            val main = openChannel(
                host = config.host,
                port = config.port,
                useTls = config.useTls,
                timeoutMs = timeoutMs,
                connectionId = 0,
                channelType = SpiceConstants.CHANNEL_MAIN,
                channelId = 0,
                channelCaps = SpiceConstants.capMask(SpiceConstants.MAIN_CAP_NAME_AND_UUID),
                password = passwordCopy
            )
            if (main is TesshResult.Failure) {
                return@withContext failConnect(main.error)
            }
            val mainConn = (main as TesshResult.Success).data
            mainChannel = mainConn

            // 2. Read MAIN_INIT & CHANNELS_LIST synchronously while handshake timeout & password are live
            val discoveredChannels = completeMainChannelInit(mainConn)

            // 3. Open Display & Inputs channels using the negotiated session_id
            val displayTarget = discoveredChannels.firstOrNull {
                it.type == SpiceConstants.CHANNEL_DISPLAY
            }
            val inputsTarget = discoveredChannels.firstOrNull {
                it.type == SpiceConstants.CHANNEL_INPUTS
            }

            if (displayTarget != null) {
                val dispResult = openChannel(
                    host = config.host,
                    port = config.port,
                    useTls = config.useTls,
                    timeoutMs = timeoutMs,
                    connectionId = sessionId,
                    channelType = SpiceConstants.CHANNEL_DISPLAY,
                    channelId = displayTarget.id,
                    channelCaps = SpiceConstants.capMask(
                        SpiceConstants.DISPLAY_CAP_SIZED_STREAM,
                        SpiceConstants.DISPLAY_CAP_MONITORS_CONFIG,
                        SpiceConstants.DISPLAY_CAP_PREF_COMPRESSION,
                        SpiceConstants.DISPLAY_CAP_MULTI_CODEC,
                        SpiceConstants.DISPLAY_CAP_CODEC_MJPEG
                    ),
                    password = passwordCopy,
                    ioBufferSize = DISPLAY_IO_BUFFER_SIZE
                )
                if (dispResult is TesshResult.Failure) {
                    return@withContext failConnect(dispResult.error)
                }
                val dispConn = (dispResult as TesshResult.Success).data
                runCatching { dispConn.socket.receiveBufferSize = DISPLAY_IO_BUFFER_SIZE }
                displayChannel = dispConn
                sendDisplayInit(dispConn)
            }

            if (inputsTarget != null) {
                val inpResult = openChannel(
                    host = config.host,
                    port = config.port,
                    useTls = config.useTls,
                    timeoutMs = timeoutMs,
                    connectionId = sessionId,
                    channelType = SpiceConstants.CHANNEL_INPUTS,
                    channelId = inputsTarget.id,
                    channelCaps = IntArray(0),
                    password = passwordCopy
                )
                if (inpResult is TesshResult.Success) {
                    inputsChannel = inpResult.data
                }
            }

            // Switch all sockets to blocking stream mode for background read loops
            mainConn.socket.soTimeout = 0
            displayChannel?.socket?.soTimeout = 0
            inputsChannel?.socket?.soTimeout = 0

            connectedFlag.set(true)
            val primary = synchronized(canvasLock) { canvas.primarySurface() }
            if (primary != null) {
                primaryWidth = primary.width
                primaryHeight = primary.height
            }
            callbacks.onConnected(
                width = primary?.width ?: 1,
                height = primary?.height ?: 1,
                desktopName = desktopName.ifBlank { config.host }
            )

            // 4. Launch channel reader loops
            mainReaderJob = sessionScope.launch { runMainLoop(mainConn, callbacks) }
            displayChannel?.let { disp ->
                displayReaderJob = sessionScope.launch { runDisplayLoop(disp, callbacks) }
            }
            inputsChannel?.let { inp ->
                inputsReaderJob = sessionScope.launch { runInputsLoop(inp) }
            }

            TesshResult.Success(Unit)
        } catch (e: SocketTimeoutException) {
            failConnect(TesshError.ConnectionTimeout)
        } catch (e: ConnectException) {
            failConnect(TesshError.HostUnreachable)
        } catch (e: UnknownHostException) {
            failConnect(TesshError.HostUnreachable)
        } catch (e: NoRouteToHostException) {
            failConnect(TesshError.HostUnreachable)
        } catch (e: SSLException) {
            failConnect(TesshError.Unknown("Error TLS SPICE: ${e.message ?: "handshake fallido"}"))
        } catch (e: IOException) {
            failConnect(TesshError.ViewerDisconnected)
        } finally {
            passwordCopy?.fill('\u0000')
        }
    }

    override fun setPaused(paused: Boolean) {
        val wasPaused = pausedFlag.getAndSet(paused)
        if (wasPaused && !paused && connectedFlag.get() && dirtyWhilePaused.compareAndSet(true, false)) {
            dirtyPendingEmit.set(false)
            lastFrameEmitNs = System.nanoTime()
            emitPrimarySnapshot(callbacks, forceFullDirty = true)
        }
    }

    override suspend fun requestFullUpdate() = withContext(ioDispatcher) {
        if (!connectedFlag.get()) return@withContext
        dirtyWhilePaused.set(false)
        dirtyPendingEmit.set(false)
        lastFrameEmitNs = System.nanoTime()
        emitPrimarySnapshot(callbacks, forceFullDirty = true)
    }

    override suspend fun sendPointerEvent(x: Int, y: Int, buttonMask: Int) = withContext(ioDispatcher) {
        if (!connectedFlag.get()) return@withContext
        val inputs = inputsChannel ?: return@withContext
        // Read volatile dimensions without contending on canvasLock held by display decoding
        val w = primaryWidth
        val h = primaryHeight
        val clampedX = if (w > 0) x.coerceIn(0, w - 1) else x.coerceAtLeast(0)
        val clampedY = if (h > 0) y.coerceIn(0, h - 1) else y.coerceAtLeast(0)

        val buttonsState = buttonMask and 0x07
        try {
            synchronized(pointerLock) {
                val prevMask = lastButtonMask
                val isButtonChange = prevMask != buttonMask
                val nowMs = System.currentTimeMillis()
                val ackStale = (nowMs - lastMotionSentMs) >= MOTION_ACK_STALE_MS
                if (ackStale && inFlightMotions >= SPICE_INPUTS_MOTION_ACK_BUNCH) {
                    inFlightMotions = 0
                }

                if (!isButtonChange && inFlightMotions >= SPICE_INPUTS_MOTION_ACK_BUNCH) {
                    // Pace pure pointer movement to server MOUSE_MOTION_ACK window, coalescing to latest coords
                    pendingMotionX = clampedX
                    pendingMotionY = clampedY
                    pendingMotionButtons = buttonsState
                    hasPendingMotion = true
                    return@withContext
                }

                hasPendingMotion = false
                sendPointerPositionLocked(inputs, clampedX, clampedY, buttonsState)
                inFlightMotions++
                lastMotionSentMs = nowMs

                if (isButtonChange) {
                    val buttonMappings = arrayOf(
                        RfbConstants.BUTTON_LEFT to SpiceConstants.MOUSE_BUTTON_LEFT,
                        RfbConstants.BUTTON_MIDDLE to SpiceConstants.MOUSE_BUTTON_MIDDLE,
                        RfbConstants.BUTTON_RIGHT to SpiceConstants.MOUSE_BUTTON_RIGHT,
                        RfbConstants.BUTTON_SCROLL_UP to SpiceConstants.MOUSE_BUTTON_UP,
                        RfbConstants.BUTTON_SCROLL_DOWN to SpiceConstants.MOUSE_BUTTON_DOWN
                    )
                    for ((rfbBit, spiceButton) in buttonMappings) {
                        val wasDown = (prevMask and rfbBit) != 0
                        val isDown = (buttonMask and rfbBit) != 0
                        if (!wasDown && isDown) {
                            val payload = SpiceByteWriter(3)
                                .writeUInt8(spiceButton)
                                .writeUInt16(buttonsState)
                                .toByteArray()
                            inputs.sendMessage(SpiceConstants.MSGC_INPUTS_MOUSE_PRESS, payload)
                        } else if (wasDown && !isDown) {
                            val payload = SpiceByteWriter(3)
                                .writeUInt8(spiceButton)
                                .writeUInt16(buttonsState)
                                .toByteArray()
                            inputs.sendMessage(SpiceConstants.MSGC_INPUTS_MOUSE_RELEASE, payload)
                        }
                    }
                    lastButtonMask = buttonMask
                }
            }
        } catch (_: IOException) {
            // Channel reader loop handles disconnect notification
        }
    }

    @Throws(IOException::class)
    private fun sendPointerPositionLocked(
        inputs: SpiceChannelConnection,
        clampedX: Int,
        clampedY: Int,
        buttonsState: Int
    ) {
        if (currentMouseMode == SpiceConstants.MOUSE_MODE_SERVER) {
            val dx = if (hasLastPointer) clampedX - lastPointerX else 0
            val dy = if (hasLastPointer) clampedY - lastPointerY else 0
            if (dx != 0 || dy != 0 || !hasLastPointer) {
                val payload = SpiceByteWriter(10)
                    .writeInt32(dx)
                    .writeInt32(dy)
                    .writeUInt16(buttonsState)
                    .toByteArray()
                inputs.sendMessage(SpiceConstants.MSGC_INPUTS_MOUSE_MOTION, payload)
            }
        } else {
            val payload = SpiceByteWriter(11)
                .writeInt32(clampedX)
                .writeInt32(clampedY)
                .writeUInt16(buttonsState)
                .writeUInt8(0) // display_id
                .toByteArray()
            inputs.sendMessage(SpiceConstants.MSGC_INPUTS_MOUSE_POSITION, payload)
        }
        lastPointerX = clampedX
        lastPointerY = clampedY
        hasLastPointer = true
    }

    override suspend fun sendKeyEvent(
        keyCode: RemoteKeyCode?,
        keySym: Int,
        xtScancode: Int,
        pressed: Boolean
    ) {
        sendXtScancode(xtScancode, pressed)
    }

    override suspend fun sendKeySym(keySym: Int, pressed: Boolean) {
        // SPICE Inputs channel uses PC/XT scancodes rather than X11 KeySyms.
    }

    override suspend fun sendXtScancode(scancode: Int, pressed: Boolean) = withContext(ioDispatcher) {
        if (!connectedFlag.get() || scancode == 0) return@withContext
        val inputs = inputsChannel ?: return@withContext
        val spiceCode = SpiceScancodes.toSpiceCode(scancode, pressed)
        if (spiceCode == 0) return@withContext
        val msgType = if (pressed) {
            SpiceConstants.MSGC_INPUTS_KEY_DOWN
        } else {
            SpiceConstants.MSGC_INPUTS_KEY_UP
        }
        val payload = SpiceByteWriter(4).writeInt32(spiceCode).toByteArray()
        try {
            inputs.sendMessage(msgType, payload)
        } catch (_: IOException) {
            // Channel reader loop handles disconnect notification
        }
    }

    override suspend fun sendClientClipboard(text: String) = withContext(ioDispatcher) {
        lastClientClipboard = text
        if (!connectedFlag.get() || !agentConnected) return@withContext
        val main = mainChannel ?: return@withContext
        try {
            if (agentSupportsByDemand) {
                sendVdagentClipboardGrab(main)
            } else {
                sendVdagentClipboardData(main, text)
            }
        } catch (_: IOException) {
            // Main reader loop handles disconnect notification
        }
    }

    override fun close() {
        if (!closedFlag.compareAndSet(false, true)) return
        connectedFlag.set(false)
        mainReaderJob?.cancel()
        displayReaderJob?.cancel()
        inputsReaderJob?.cancel()
        pendingFlushJob?.cancel()
        sessionScope.cancel()
        runCatching { mainChannel?.close() }
        runCatching { displayChannel?.close() }
        runCatching { inputsChannel?.close() }
        mainChannel = null
        displayChannel = null
        inputsChannel = null
        synchronized(canvasLock) {
            canvas.release()
        }
    }

    private fun failConnect(error: TesshError): TesshResult.Failure {
        close()
        return TesshResult.Failure(error)
    }

    private fun openChannel(
        host: String,
        port: Int,
        useTls: Boolean,
        timeoutMs: Int,
        connectionId: Int,
        channelType: Int,
        channelId: Int,
        channelCaps: IntArray,
        password: CharArray?,
        ioBufferSize: Int = IO_BUFFER_SIZE
    ): TesshResult<SpiceChannelConnection> {
        val sock = socketFactory.createSocket(host, port, useTls, timeoutMs)
        sock.soTimeout = timeoutMs
        val conn = SpiceChannelConnection(sock, ioBufferSize)
        val commonCaps = SpiceConstants.capMask(
            SpiceConstants.COMMON_CAP_PROTOCOL_AUTH_SELECTION,
            SpiceConstants.COMMON_CAP_AUTH_SPICE,
            SpiceConstants.COMMON_CAP_MINI_HEADER
        )
        return try {
            val linkMess = SpiceWireCodec.encodeLinkMess(
                connectionId = connectionId,
                channelType = channelType,
                channelId = channelId,
                commonCaps = commonCaps,
                channelCaps = channelCaps
            )
            conn.writeRaw(linkMess)

            val reply = SpiceWireCodec.readLinkReply(conn.input)
            if (reply.error != SpiceConstants.LINK_ERR_OK) {
                conn.close()
                return TesshResult.Failure(SpiceTicketAuth.mapLinkError(reply.error))
            }

            conn.serverCommonCaps = reply.commonCaps
            conn.serverChannelCaps = reply.channelCaps
            conn.useMiniHeader = SpiceConstants.hasCap(
                reply.commonCaps,
                SpiceConstants.COMMON_CAP_MINI_HEADER
            )

            // Send auth mechanism selection if mutually supported
            if (SpiceConstants.hasCap(reply.commonCaps, SpiceConstants.COMMON_CAP_PROTOCOL_AUTH_SELECTION)) {
                SpiceWireCodec.writeUInt32Le(conn.output, SpiceConstants.COMMON_CAP_AUTH_SPICE)
            }

            // Encrypt and transmit RSA-OAEP ticket (128 bytes)
            val encryptedTicket = SpiceTicketAuth.encryptTicket(reply.pubKeyDer, password)
            conn.writeRaw(encryptedTicket)

            val authResult = SpiceWireCodec.readUInt32Le(conn.input)
            if (authResult != SpiceConstants.LINK_ERR_OK) {
                conn.close()
                return TesshResult.Failure(SpiceTicketAuth.mapLinkError(authResult))
            }

            TesshResult.Success(conn)
        } catch (e: IOException) {
            conn.close()
            throw e
        } catch (e: Exception) {
            conn.close()
            TesshResult.Failure(TesshError.Unknown("Error en handshake SPICE: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    @Throws(IOException::class)
    private fun completeMainChannelInit(main: SpiceChannelConnection): List<SpiceChannelId> {
        var gotInit = false
        var channels: List<SpiceChannelId>? = null
        var guard = 0

        while ((!gotInit || channels == null) && guard++ < MAX_INIT_MESSAGES) {
            val frame = main.readMessage()
            val messages = SpiceWireCodec.expandSubMessages(frame)
            for (msg in messages) {
                if (main.handleCommonMessage(msg)) continue
                when (msg.type) {
                    SpiceConstants.MSG_MAIN_INIT -> {
                        parseMainInit(main, msg.payload)
                        gotInit = true
                    }
                    SpiceConstants.MSG_MAIN_CHANNELS_LIST -> {
                        channels = parseChannelsList(msg.payload)
                    }
                    SpiceConstants.MSG_MAIN_NAME -> {
                        parseMainName(msg.payload)?.let { desktopName = it }
                    }
                    SpiceConstants.MSG_MAIN_MOUSE_MODE -> {
                        parseMouseMode(msg.payload)
                    }
                    SpiceConstants.MSG_MAIN_AGENT_CONNECTED,
                    SpiceConstants.MSG_MAIN_AGENT_CONNECTED_TOKENS -> {
                        onAgentConnected(main)
                    }
                    SpiceConstants.MSG_MAIN_AGENT_DATA -> {
                        handleVdagentData(main, msg.payload, callbacks)
                    }
                }
            }
            main.onMessageReceived(frame.type)
        }
        return channels.orEmpty()
    }

    @Throws(IOException::class)
    private fun parseMainInit(main: SpiceChannelConnection, payload: ByteArray) {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 24) return
        sessionId = reader.readInt32()
        reader.readInt32() // display_channels_hint
        supportedMouseModes = reader.readInt32()
        currentMouseMode = reader.readInt32()
        val agentConn = reader.readInt32()
        reader.readInt32() // agent_tokens

        if ((supportedMouseModes and SpiceConstants.MOUSE_MODE_CLIENT) != 0 &&
            currentMouseMode != SpiceConstants.MOUSE_MODE_CLIENT
        ) {
            val modePayload = SpiceByteWriter(2)
                .writeUInt16(SpiceConstants.MOUSE_MODE_CLIENT)
                .toByteArray()
            main.sendMessage(SpiceConstants.MSGC_MAIN_MOUSE_MODE_REQUEST, modePayload)
        }

        if (agentConn != 0) {
            onAgentConnected(main)
        }

        // Request channel list from server
        main.sendMessage(SpiceConstants.MSGC_MAIN_ATTACH_CHANNELS, ByteArray(0))
    }

    private fun parseChannelsList(payload: ByteArray): List<SpiceChannelId> {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 4) return emptyList()
        val count = reader.readInt32().coerceIn(0, 64)
        val list = ArrayList<SpiceChannelId>(count)
        for (i in 0 until count) {
            if (reader.remaining < 2) break
            val type = reader.readUInt8()
            val id = reader.readUInt8()
            list.add(SpiceChannelId(type = type, id = id))
        }
        return list
    }

    private fun parseMainName(payload: ByteArray): String? {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 4) return null
        val len = reader.readInt32().coerceIn(0, reader.remaining)
        if (len == 0) return null
        val raw = reader.readBytes(len)
        return String(raw, StandardCharsets.UTF_8).trimEnd('\u0000').takeIf { it.isNotBlank() }
    }

    private fun parseMouseMode(payload: ByteArray) {
        val reader = SpiceByteReader(payload)
        when {
            reader.remaining >= 4 && payload.size == 4 -> {
                supportedMouseModes = reader.readUInt16()
                currentMouseMode = reader.readUInt16()
            }
            reader.remaining >= 8 -> {
                supportedMouseModes = reader.readInt32()
                currentMouseMode = reader.readInt32()
            }
        }
    }

    @Throws(IOException::class)
    private fun sendDisplayInit(display: SpiceChannelConnection) {
        val initPayload = SpiceByteWriter(14)
            .writeUInt8(1) // pixmap_cache_id
            .writeInt64(PIXMAP_CACHE_SIZE_PIXELS)
            .writeUInt8(0) // glz_dictionary_id
            .writeInt32(0) // glz_dictionary_window_size
            .toByteArray()
        display.sendMessage(SpiceConstants.MSGC_DISPLAY_INIT, initPayload)

        if (SpiceConstants.hasCap(display.serverChannelCaps, SpiceConstants.DISPLAY_CAP_PREF_COMPRESSION)) {
            val compPayload = SpiceByteWriter(1)
                .writeUInt8(SpiceConstants.IMAGE_COMPRESSION_LZ)
                .toByteArray()
            display.sendMessage(SpiceConstants.MSGC_DISPLAY_PREFERRED_COMPRESSION, compPayload)
        }
    }

    private fun runMainLoop(main: SpiceChannelConnection, cb: RemoteDisplayCallbacks) {
        try {
            while (sessionScope.isActive && connectedFlag.get()) {
                val frame = main.readMessage()
                for (msg in SpiceWireCodec.expandSubMessages(frame)) {
                    if (main.handleCommonMessage(msg)) continue
                    when (msg.type) {
                        SpiceConstants.MSG_MAIN_MOUSE_MODE -> parseMouseMode(msg.payload)
                        SpiceConstants.MSG_MAIN_NAME -> {
                            parseMainName(msg.payload)?.let { desktopName = it }
                        }
                        SpiceConstants.MSG_MAIN_AGENT_CONNECTED,
                        SpiceConstants.MSG_MAIN_AGENT_CONNECTED_TOKENS -> onAgentConnected(main)
                        SpiceConstants.MSG_MAIN_AGENT_DISCONNECTED -> {
                            agentConnected = false
                        }
                        SpiceConstants.MSG_MAIN_AGENT_DATA -> handleVdagentData(main, msg.payload, cb)
                    }
                }
                main.onMessageReceived(frame.type)
            }
        } catch (_: EOFException) {
            notifyDisconnectOnce(cb)
        } catch (_: SocketException) {
            notifyDisconnectOnce(cb)
        } catch (_: IOException) {
            notifyDisconnectOnce(cb)
        }
    }

    private fun runDisplayLoop(display: SpiceChannelConnection, cb: RemoteDisplayCallbacks) {
        try {
            while (sessionScope.isActive && connectedFlag.get()) {
                val frame = display.readMessage()
                var primaryModified = false
                var resized: Pair<Int, Int>? = null

                for (msg in SpiceWireCodec.expandSubMessages(frame)) {
                    if (display.handleCommonMessage(msg)) continue
                    synchronized(canvasLock) {
                        when (msg.type) {
                            SpiceConstants.MSG_DISPLAY_SURFACE_CREATE -> {
                                val surface = canvas.handleSurfaceCreate(msg.payload)
                                if (surface != null && surface.isPrimary) {
                                    resized = surface.width to surface.height
                                    primaryModified = true
                                }
                            }
                            SpiceConstants.MSG_DISPLAY_SURFACE_DESTROY -> {
                                canvas.handleSurfaceDestroy(msg.payload)
                            }
                            SpiceConstants.MSG_DISPLAY_MODE -> {
                                val surface = canvas.handleDisplayMode(msg.payload)
                                if (surface != null && surface.isPrimary) {
                                    resized = surface.width to surface.height
                                    primaryModified = true
                                }
                            }
                            SpiceConstants.MSG_DISPLAY_MARK -> {
                                primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_RESET -> {
                                canvas.handleReset()
                            }
                            SpiceConstants.MSG_DISPLAY_DRAW_FILL -> {
                                if (canvas.handleDrawFill(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_DRAW_COPY -> {
                                if (canvas.handleDrawCopy(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_DRAW_OPAQUE -> {
                                if (canvas.handleDrawOpaque(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_DRAW_ALPHA_BLEND -> {
                                if (canvas.handleDrawAlphaBlend(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_DRAW_BLACKNESS -> {
                                if (canvas.handleDrawBlackness(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_DRAW_WHITENESS -> {
                                if (canvas.handleDrawWhiteness(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_DRAW_INVERS -> {
                                if (canvas.handleDrawInvers(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_COPY_BITS -> {
                                if (canvas.handleCopyBits(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_INVAL_LIST -> {
                                canvas.handleInvalList(msg.payload)
                            }
                            SpiceConstants.MSG_DISPLAY_INVAL_ALL_PIXMAPS -> {
                                canvas.handleInvalAllPixmaps()
                            }
                            SpiceConstants.MSG_DISPLAY_INVAL_PALETTE -> {
                                canvas.handleInvalPalette(msg.payload)
                            }
                            SpiceConstants.MSG_DISPLAY_INVAL_ALL_PALETTES -> {
                                canvas.handleInvalAllPalettes()
                            }
                            SpiceConstants.MSG_DISPLAY_STREAM_CREATE -> {
                                canvas.handleStreamCreate(msg.payload)
                            }
                            SpiceConstants.MSG_DISPLAY_STREAM_DATA -> {
                                if (canvas.handleStreamData(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_STREAM_DATA_SIZED -> {
                                if (canvas.handleStreamDataSized(msg.payload)) primaryModified = true
                            }
                            SpiceConstants.MSG_DISPLAY_STREAM_CLIP -> {
                                canvas.handleStreamClip(msg.payload)
                            }
                            SpiceConstants.MSG_DISPLAY_STREAM_DESTROY -> {
                                canvas.handleStreamDestroy(msg.payload)
                            }
                            SpiceConstants.MSG_DISPLAY_STREAM_DESTROY_ALL -> {
                                canvas.handleStreamDestroyAll()
                            }
                        }
                    }
                }
                display.onMessageReceived(frame.type)

                resized?.let { (w, h) ->
                    primaryWidth = w
                    primaryHeight = h
                    cb.onDesktopSizeChanged(w, h)
                }
                if (primaryModified) {
                    if (pausedFlag.get()) {
                        dirtyWhilePaused.set(true)
                    } else {
                        dirtyPendingEmit.set(true)
                        val moreBuffered = display.hasBufferedBytes()
                        val nowNs = System.nanoTime()
                        val elapsedNs = nowNs - lastFrameEmitNs
                        val shouldEmitNow = resized != null ||
                            (elapsedNs >= FRAME_INTERVAL_NS && (!moreBuffered || elapsedNs >= MAX_BURST_HOLD_NS))

                        if (shouldEmitNow) {
                            if (dirtyPendingEmit.compareAndSet(true, false)) {
                                lastFrameEmitNs = nowNs
                                emitPrimarySnapshot(cb, forceFullDirty = resized != null)
                            }
                        } else if (!moreBuffered) {
                            val waitMs = ((FRAME_INTERVAL_NS - elapsedNs) / 1_000_000L).coerceIn(1L, 16L)
                            scheduleDeferredFrameFlush(cb, waitMs)
                        }
                    }
                }
            }
        } catch (_: EOFException) {
            notifyDisconnectOnce(cb)
        } catch (_: SocketException) {
            notifyDisconnectOnce(cb)
        } catch (_: IOException) {
            notifyDisconnectOnce(cb)
        }
    }

    private fun scheduleDeferredFrameFlush(cb: RemoteDisplayCallbacks, waitMs: Long) {
        if (pendingFlushJob?.isActive == true) return
        pendingFlushJob = sessionScope.launch {
            delay(waitMs)
            if (!pausedFlag.get() && connectedFlag.get() && dirtyPendingEmit.compareAndSet(true, false)) {
                lastFrameEmitNs = System.nanoTime()
                emitPrimarySnapshot(cb)
            }
        }
    }

    private fun runInputsLoop(inputs: SpiceChannelConnection) {
        try {
            while (sessionScope.isActive && connectedFlag.get()) {
                val frame = inputs.readMessage()
                for (msg in SpiceWireCodec.expandSubMessages(frame)) {
                    if (inputs.handleCommonMessage(msg)) continue
                    if (msg.type == SpiceConstants.MSG_INPUTS_MOUSE_MOTION_ACK) {
                        synchronized(pointerLock) {
                            inFlightMotions = (inFlightMotions - SPICE_INPUTS_MOTION_ACK_BUNCH).coerceAtLeast(0)
                            if (hasPendingMotion && connectedFlag.get()) {
                                val px = pendingMotionX
                                val py = pendingMotionY
                                val btns = pendingMotionButtons
                                hasPendingMotion = false
                                sendPointerPositionLocked(inputs, px, py, btns)
                                inFlightMotions++
                                lastMotionSentMs = System.currentTimeMillis()
                            }
                        }
                    }
                }
                inputs.onMessageReceived(frame.type)
            }
        } catch (_: IOException) {
            // Main/Display loops govern overall disconnect lifecycle
        }
    }

    private fun emitPrimarySnapshot(cb: RemoteDisplayCallbacks?, forceFullDirty: Boolean = false) {
        val callback = cb ?: return
        val snapshot = synchronized(canvasLock) { canvas.snapshotPrimary(forceFullDirty) } ?: return
        callback.onFramebufferUpdate(snapshot)
    }

    private fun onAgentConnected(main: SpiceChannelConnection) {
        if (agentConnected) return
        agentConnected = true
        runCatching {
            val startPayload = SpiceByteWriter(4).writeInt32(AGENT_INITIAL_TOKENS).toByteArray()
            main.sendMessage(SpiceConstants.MSGC_MAIN_AGENT_START, startPayload)
            sendVdagentAnnounceCapabilities(main, request = 1)
        }
    }

    private fun handleVdagentData(
        main: SpiceChannelConnection,
        payload: ByteArray,
        cb: RemoteDisplayCallbacks?
    ) {
        if (payload.size < 20) return
        val reader = SpiceByteReader(payload)
        val protocol = reader.readInt32()
        if (protocol != SpiceConstants.VD_AGENT_PROTOCOL) return
        val type = reader.readInt32()
        reader.readInt64() // opaque
        val dataSize = reader.readInt32().coerceIn(0, reader.remaining)
        val data = if (dataSize > 0) reader.readBytes(dataSize) else ByteArray(0)

        when (type) {
            SpiceConstants.VD_AGENT_ANNOUNCE_CAPABILITIES -> {
                if (data.size >= 8) {
                    val capReader = SpiceByteReader(data)
                    val request = capReader.readInt32()
                    val caps0 = capReader.readInt32()
                    val caps = intArrayOf(caps0)
                    agentSupportsByDemand = SpiceConstants.hasCap(
                        caps,
                        SpiceConstants.VD_AGENT_CAP_CLIPBOARD_BY_DEMAND
                    )
                    agentUsesClipboardSelection = SpiceConstants.hasCap(
                        caps,
                        SpiceConstants.VD_AGENT_CAP_CLIPBOARD_SELECTION
                    )
                    if (request != 0) {
                        runCatching { sendVdagentAnnounceCapabilities(main, request = 0) }
                    }
                }
            }

            SpiceConstants.VD_AGENT_CLIPBOARD_GRAB -> {
                if (autoSyncClipboard) {
                    runCatching { sendVdagentClipboardRequest(main) }
                }
            }

            SpiceConstants.VD_AGENT_CLIPBOARD -> {
                if (!autoSyncClipboard) return
                val clipReader = SpiceByteReader(data)
                if (agentUsesClipboardSelection) {
                    if (clipReader.remaining < 4) return
                    clipReader.skip(4) // selection (u8) + reserved[3]
                }
                if (clipReader.remaining < 4) return
                val clipType = clipReader.readInt32()
                if (clipType == SpiceConstants.VD_AGENT_CLIPBOARD_UTF8_TEXT) {
                    val textBytes = clipReader.readBytes(clipReader.remaining)
                    val text = String(textBytes, StandardCharsets.UTF_8).trimEnd('\u0000')
                    cb?.onRemoteClipboard(text)
                }
            }

            SpiceConstants.VD_AGENT_CLIPBOARD_REQUEST -> {
                runCatching { sendVdagentClipboardData(main, lastClientClipboard) }
            }
        }
    }

    @Throws(IOException::class)
    private fun sendVdagentMessage(main: SpiceChannelConnection, type: Int, body: ByteArray) {
        val msg = SpiceByteWriter(20 + body.size)
            .writeInt32(SpiceConstants.VD_AGENT_PROTOCOL)
            .writeInt32(type)
            .writeInt64(0L) // opaque
            .writeInt32(body.size)
            .writeBytes(body)
            .toByteArray()
        main.sendMessage(SpiceConstants.MSGC_MAIN_AGENT_DATA, msg)
    }

    @Throws(IOException::class)
    private fun sendVdagentAnnounceCapabilities(main: SpiceChannelConnection, request: Int) {
        val capMask = (1 shl SpiceConstants.VD_AGENT_CAP_CLIPBOARD) or
            (1 shl SpiceConstants.VD_AGENT_CAP_CLIPBOARD_BY_DEMAND)
        val body = SpiceByteWriter(8)
            .writeInt32(request)
            .writeInt32(capMask)
            .toByteArray()
        sendVdagentMessage(main, SpiceConstants.VD_AGENT_ANNOUNCE_CAPABILITIES, body)
    }

    @Throws(IOException::class)
    private fun sendVdagentClipboardRequest(main: SpiceChannelConnection) {
        val body = SpiceByteWriter(8)
        if (agentUsesClipboardSelection) {
            body.writeUInt8(0).writeUInt8(0).writeUInt8(0).writeUInt8(0)
        }
        body.writeInt32(SpiceConstants.VD_AGENT_CLIPBOARD_UTF8_TEXT)
        sendVdagentMessage(main, SpiceConstants.VD_AGENT_CLIPBOARD_REQUEST, body.toByteArray())
    }

    @Throws(IOException::class)
    private fun sendVdagentClipboardGrab(main: SpiceChannelConnection) {
        val body = SpiceByteWriter(8)
        if (agentUsesClipboardSelection) {
            body.writeUInt8(0).writeUInt8(0).writeUInt8(0).writeUInt8(0)
        }
        body.writeInt32(SpiceConstants.VD_AGENT_CLIPBOARD_UTF8_TEXT)
        sendVdagentMessage(main, SpiceConstants.VD_AGENT_CLIPBOARD_GRAB, body.toByteArray())
    }

    @Throws(IOException::class)
    private fun sendVdagentClipboardData(main: SpiceChannelConnection, text: String) {
        val utf8 = text.toByteArray(StandardCharsets.UTF_8)
        val body = SpiceByteWriter(8 + utf8.size)
        if (agentUsesClipboardSelection) {
            body.writeUInt8(0).writeUInt8(0).writeUInt8(0).writeUInt8(0)
        }
        body.writeInt32(SpiceConstants.VD_AGENT_CLIPBOARD_UTF8_TEXT)
        body.writeBytes(utf8)
        sendVdagentMessage(main, SpiceConstants.VD_AGENT_CLIPBOARD, body.toByteArray())
    }

    private fun notifyDisconnectOnce(cb: RemoteDisplayCallbacks) {
        if (!closedFlag.get() && disconnectNotified.compareAndSet(false, true)) {
            connectedFlag.set(false)
            cb.onDisconnected(TesshError.ViewerDisconnected)
        }
    }

    private class SpiceChannelConnection(
        val socket: Socket,
        ioBufferSize: Int = IO_BUFFER_SIZE
    ) {
        val input: InputStream = BufferedInputStream(socket.getInputStream(), ioBufferSize)
        val output: OutputStream = BufferedOutputStream(socket.getOutputStream(), IO_BUFFER_SIZE)

        fun hasBufferedBytes(): Boolean = runCatching { input.available() > 0 }.getOrDefault(false)
        private val writeLock = Any()
        private var outSerial: Long = 0L

        var useMiniHeader: Boolean = false
        var serverCommonCaps: IntArray = IntArray(0)
        var serverChannelCaps: IntArray = IntArray(0)
        private var ackWindow: Int = 0
        private var ackCount: Int = 0

        @Throws(IOException::class)
        fun writeRaw(bytes: ByteArray) {
            synchronized(writeLock) {
                output.write(bytes)
                output.flush()
            }
        }

        @Throws(IOException::class)
        fun sendMessage(type: Int, payload: ByteArray) {
            synchronized(writeLock) {
                outSerial++
                SpiceWireCodec.writeMessage(output, useMiniHeader, outSerial, type, payload)
            }
        }

        @Throws(IOException::class)
        fun readMessage(): SpiceMessageFrame = SpiceWireCodec.readMessage(input, useMiniHeader)

        @Throws(IOException::class)
        fun handleCommonMessage(msg: SpiceMessageFrame): Boolean = when (msg.type) {
            SpiceConstants.MSG_SET_ACK -> {
                val reader = SpiceByteReader(msg.payload)
                if (reader.remaining >= 8) {
                    val generation = reader.readInt32()
                    ackWindow = reader.readInt32().coerceAtLeast(0)
                    ackCount = 0
                    val syncPayload = SpiceByteWriter(4).writeInt32(generation).toByteArray()
                    sendMessage(SpiceConstants.MSGC_ACK_SYNC, syncPayload)
                }
                true
            }

            SpiceConstants.MSG_PING -> {
                val reader = SpiceByteReader(msg.payload)
                if (reader.remaining >= 12) {
                    val id = reader.readInt32()
                    val timestamp = reader.readInt64()
                    val pongPayload = SpiceByteWriter(12)
                        .writeInt32(id)
                        .writeInt64(timestamp)
                        .toByteArray()
                    sendMessage(SpiceConstants.MSGC_PONG, pongPayload)
                }
                true
            }

            SpiceConstants.MSG_DISCONNECTING -> {
                throw EOFException("SPICE server requested channel disconnect")
            }

            SpiceConstants.MSG_NOTIFY,
            SpiceConstants.MSG_WAIT_FOR_CHANNELS,
            SpiceConstants.MSG_MIGRATE,
            SpiceConstants.MSG_MIGRATE_DATA -> true

            else -> false
        }

        @Throws(IOException::class)
        fun onMessageReceived(outerMessageType: Int) {
            if (ackWindow > 0 && outerMessageType != SpiceConstants.MSG_SET_ACK) {
                ackCount++
                if (ackCount >= ackWindow) {
                    ackCount = 0
                    sendMessage(SpiceConstants.MSGC_ACK, ByteArray(0))
                }
            }
        }

        fun close() {
            runCatching { input.close() }
            runCatching { output.close() }
            runCatching { socket.close() }
        }
    }

    companion object {
        private const val IO_BUFFER_SIZE = 32 * 1024
        private const val DISPLAY_IO_BUFFER_SIZE = 256 * 1024
        private const val PIXMAP_CACHE_SIZE_PIXELS = 4_000_000L
        private const val AGENT_INITIAL_TOKENS = 10
        private const val MAX_INIT_MESSAGES = 64
        private const val FRAME_INTERVAL_NS = 16_000_000L // up to ~60 FPS UI emission
        private const val MAX_BURST_HOLD_NS = 24_000_000L // never hold a burst > 24ms (~42+ FPS floor)
        private const val SPICE_INPUTS_MOTION_ACK_BUNCH = 4
        private const val MOTION_ACK_STALE_MS = 200L
    }
}
