package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure Kotlin RFB 3.8 (VNC) client requiring zero native dependencies.
 *
 * Implements:
 * - ProtocolVersion negotiation (RFB 3.8 / 3.7 / 3.3)
 * - Security Types: `None (1)` and `VNC Authentication (2)` with bit-reversed DES challenge-response
 * - `ClientInit` (shared=1) and `ServerInit`
 * - `SetPixelFormat` (32-bit BGRA/ARGB compatible with Android IntArray/Bitmap)
 * - `SetEncodings` (`CopyRect`, `Tight`, `ZRLE`, `Raw`, `DesktopSize`)
 * - Double-buffered `FramebufferUpdate` decoding with pause/resume throttling for background tabs
 * - `PointerEvent`, `KeyEvent` (X11 KeySyms), and bidirectional `ClientCutText` / `ServerCutText`
 */
class VncDisplayClient(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val jpegDecoder: VncJpegDecoder = AndroidVncJpegDecoder,
    private val socketFactory: (host: String, port: Int, timeoutMs: Int) -> Socket = { host, port, timeoutMs ->
        Socket().apply {
            tcpNoDelay = true
            connect(InetSocketAddress(host, port), timeoutMs)
        }
    }
) : RemoteDisplaySession {

    override val protocol: ViewerProtocol = ViewerProtocol.VNC

    private val connectedFlag = AtomicBoolean(false)
    override val isConnected: Boolean
        get() = connectedFlag.get()

    private val closedFlag = AtomicBoolean(false)
    private val pausedState = MutableStateFlow(false)
    private val writeLock = Any()

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null
    private var decoder: VncFrameDecoder? = null
    private var callbacks: RemoteDisplayCallbacks? = null
    private var autoSyncClipboard: Boolean = true

    private val sessionScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private var readerJob: Job? = null

    override suspend fun connect(
        config: RemoteDisplayConfig,
        callbacks: RemoteDisplayCallbacks
    ): TesshResult<Unit> = withContext(ioDispatcher) {
        if (closedFlag.get()) {
            return@withContext TesshResult.Failure(TesshError.ViewerDisconnected)
        }

        this@VncDisplayClient.callbacks = callbacks
        this@VncDisplayClient.autoSyncClipboard = config.autoSyncClipboard
        val timeoutMs = (config.connectionTimeoutSec.coerceAtLeast(1)) * 1000

        try {
            val sock = socketFactory(config.host, config.port, timeoutMs)
            sock.soTimeout = timeoutMs
            socket = sock

            val dataIn = DataInputStream(BufferedInputStream(sock.getInputStream(), IO_BUFFER_SIZE))
            val dataOut = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), IO_BUFFER_SIZE))
            input = dataIn
            output = dataOut

            // 1. ProtocolVersion handshake
            val banner = ByteArray(12)
            dataIn.readFully(banner)
            val serverVersion = VncRfbHandshake.parseServerVersion(banner)
                ?: return@withContext failConnect(
                    TesshError.Unknown("El servidor VNC envió una cabecera RFB inválida")
                )
            val negotiated = VncRfbHandshake.negotiateVersion(serverVersion)
            synchronized(writeLock) {
                dataOut.write(negotiated.toProtocolString().toByteArray(StandardCharsets.US_ASCII))
                dataOut.flush()
            }

            // 2. Security negotiation & authentication
            val authResult = performSecurityHandshake(dataIn, dataOut, negotiated, config.password)
            if (authResult is TesshResult.Failure) {
                return@withContext failConnect(authResult.error)
            }

            // 3. ClientInit (shared = 1)
            synchronized(writeLock) {
                dataOut.writeByte(1)
                dataOut.flush()
            }

            // 4. ServerInit
            val fbWidth = dataIn.readUnsignedShort().coerceAtLeast(1)
            val fbHeight = dataIn.readUnsignedShort().coerceAtLeast(1)
            val serverPixelFormatBytes = ByteArray(16)
            dataIn.readFully(serverPixelFormatBytes)
            val nameLen = dataIn.readInt().coerceIn(0, MAX_DESKTOP_NAME_BYTES)
            val nameBytes = ByteArray(nameLen)
            if (nameLen > 0) dataIn.readFully(nameBytes)
            val desktopName = String(nameBytes, StandardCharsets.UTF_8).ifBlank { config.host }

            // 5. Configure 32-bit Android ARGB pixel format & supported encodings
            sendSetPixelFormatLocked(dataOut, RfbPixelFormat.ANDROID_ARGB_32)
            sendSetEncodingsLocked(dataOut)

            val frameDecoder = VncFrameDecoder(fbWidth, fbHeight, jpegDecoder)
            decoder = frameDecoder

            // Switch to blocking stream reads now that handshake succeeded
            sock.soTimeout = 0
            connectedFlag.set(true)
            callbacks.onConnected(fbWidth, fbHeight, desktopName)

            // Request initial full framebuffer
            sendFramebufferUpdateRequestLocked(dataOut, incremental = false, 0, 0, fbWidth, fbHeight)

            // Launch server-to-client read loop
            readerJob = sessionScope.launch {
                runServerReadLoop(dataIn, dataOut, frameDecoder, callbacks)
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
        } catch (e: IOException) {
            failConnect(TesshError.ViewerDisconnected)
        }
    }

    override fun setPaused(paused: Boolean) {
        val wasPaused = pausedState.value
        pausedState.value = paused
        if (wasPaused && !paused && connectedFlag.get()) {
            sessionScope.launch {
                requestFullUpdate()
            }
        }
    }

    override suspend fun requestFullUpdate() = withContext(ioDispatcher) {
        if (!connectedFlag.get()) return@withContext
        val out = output ?: return@withContext
        val dec = decoder ?: return@withContext
        try {
            synchronized(writeLock) {
                sendFramebufferUpdateRequestLocked(out, incremental = false, 0, 0, dec.width, dec.height)
            }
        } catch (_: IOException) {
            // Read loop will handle disconnect notification
        }
    }

    override suspend fun sendPointerEvent(x: Int, y: Int, buttonMask: Int) = withContext(ioDispatcher) {
        if (!connectedFlag.get()) return@withContext
        val out = output ?: return@withContext
        val dec = decoder ?: return@withContext
        val clampedX = x.coerceIn(0, (dec.width - 1).coerceAtLeast(0))
        val clampedY = y.coerceIn(0, (dec.height - 1).coerceAtLeast(0))
        try {
            synchronized(writeLock) {
                out.writeByte(RfbConstants.MSG_C2S_POINTER_EVENT)
                out.writeByte(buttonMask and 0xFF)
                out.writeShort(clampedX)
                out.writeShort(clampedY)
                out.flush()
            }
        } catch (_: IOException) {
            // Read loop handles disconnect
        }
    }

    override suspend fun sendKeyEvent(
        keyCode: RemoteKeyCode?,
        keySym: Int,
        xtScancode: Int,
        pressed: Boolean
    ) {
        sendKeySym(keySym, pressed)
    }

    override suspend fun sendKeySym(keySym: Int, pressed: Boolean) = withContext(ioDispatcher) {
        if (!connectedFlag.get() || keySym == 0) return@withContext
        val out = output ?: return@withContext
        try {
            synchronized(writeLock) {
                out.writeByte(RfbConstants.MSG_C2S_KEY_EVENT)
                out.writeByte(if (pressed) 1 else 0)
                out.writeShort(0) // 2 bytes padding
                out.writeInt(keySym)
                out.flush()
            }
        } catch (_: IOException) {
            // Read loop handles disconnect
        }
    }

    override suspend fun sendXtScancode(scancode: Int, pressed: Boolean) {
        // VNC RFB 3.8 uses X11 KeySyms rather than XT scancodes.
    }

    override suspend fun sendClientClipboard(text: String) = withContext(ioDispatcher) {
        if (!connectedFlag.get()) return@withContext
        val out = output ?: return@withContext
        val payload = text.toByteArray(StandardCharsets.ISO_8859_1)
        try {
            synchronized(writeLock) {
                out.writeByte(RfbConstants.MSG_C2S_CLIENT_CUT_TEXT)
                out.writeByte(0)
                out.writeShort(0) // 3 bytes padding total
                out.writeInt(payload.size)
                out.write(payload)
                out.flush()
            }
        } catch (_: IOException) {
            // Read loop handles disconnect
        }
    }

    override fun close() {
        if (!closedFlag.compareAndSet(false, true)) return
        connectedFlag.set(false)
        pausedState.value = false
        readerJob?.cancel()
        sessionScope.cancel()
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        decoder?.release()
        input = null
        output = null
        socket = null
        decoder = null
    }

    private fun failConnect(error: TesshError): TesshResult.Failure {
        close()
        return TesshResult.Failure(error)
    }

    @Throws(IOException::class)
    private fun performSecurityHandshake(
        dataIn: DataInputStream,
        dataOut: DataOutputStream,
        version: RfbVersion,
        password: CharArray?
    ): TesshResult<Unit> {
        val selectedType: Int = if (version >= VncRfbHandshake.VERSION_3_7) {
            val count = dataIn.readUnsignedByte()
            if (count == 0) {
                val reason = readReasonString(dataIn)
                return TesshResult.Failure(
                    if (reason.isBlank()) TesshError.AuthenticationFailed else TesshError.Unknown(reason)
                )
            }
            val offered = IntArray(count) { dataIn.readUnsignedByte() }
            val chosen = VncRfbHandshake.selectSecurityType(
                offeredTypes = offered,
                hasPassword = password != null && password.isNotEmpty()
            ) ?: return TesshResult.Failure(TesshError.AuthenticationFailed)

            synchronized(writeLock) {
                dataOut.writeByte(chosen)
                dataOut.flush()
            }
            chosen
        } else {
            val type = dataIn.readInt()
            if (type == RfbConstants.SECURITY_INVALID) {
                val reason = readReasonString(dataIn)
                return TesshResult.Failure(
                    if (reason.isBlank()) TesshError.AuthenticationFailed else TesshError.Unknown(reason)
                )
            }
            type
        }

        return when (selectedType) {
            RfbConstants.SECURITY_NONE -> {
                if (version >= VncRfbHandshake.VERSION_3_8) {
                    readSecurityResult(dataIn, version)
                } else {
                    TesshResult.Success(Unit)
                }
            }
            RfbConstants.SECURITY_VNC_AUTH -> {
                val challenge = ByteArray(16)
                dataIn.readFully(challenge)
                val pwd = password ?: CharArray(0)
                val response = VncDesCipher.encryptChallenge(challenge, pwd)
                synchronized(writeLock) {
                    dataOut.write(response)
                    dataOut.flush()
                }
                response.fill(0)
                readSecurityResult(dataIn, version)
            }
            else -> TesshResult.Failure(TesshError.AuthenticationFailed)
        }
    }

    @Throws(IOException::class)
    private fun readSecurityResult(dataIn: DataInputStream, version: RfbVersion): TesshResult<Unit> {
        val status = dataIn.readInt()
        if (status == RfbConstants.SECURITY_RESULT_OK) {
            return TesshResult.Success(Unit)
        }
        if (version >= VncRfbHandshake.VERSION_3_8) {
            runCatching { readReasonString(dataIn) }
        }
        return TesshResult.Failure(TesshError.AuthenticationFailed)
    }

    @Throws(IOException::class)
    private fun readReasonString(dataIn: DataInputStream): String {
        val len = dataIn.readInt().coerceIn(0, MAX_REASON_BYTES)
        if (len == 0) return ""
        val bytes = ByteArray(len)
        dataIn.readFully(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    @Throws(IOException::class)
    private fun sendSetPixelFormatLocked(out: DataOutputStream, format: RfbPixelFormat) {
        synchronized(writeLock) {
            out.writeByte(RfbConstants.MSG_C2S_SET_PIXEL_FORMAT)
            out.writeByte(0)
            out.writeShort(0) // 3 bytes padding
            out.write(format.toWireBytes())
            out.flush()
        }
    }

    @Throws(IOException::class)
    private fun sendSetEncodingsLocked(out: DataOutputStream) {
        val encodings = intArrayOf(
            RfbConstants.ENCODING_COPY_RECT,
            RfbConstants.ENCODING_TIGHT,
            RfbConstants.ENCODING_ZRLE,
            RfbConstants.ENCODING_RAW,
            RfbConstants.ENCODING_DESKTOP_SIZE,
            RfbConstants.ENCODING_TIGHT_QUALITY_LEVEL_6,
            RfbConstants.ENCODING_COMPRESS_LEVEL_6
        )
        synchronized(writeLock) {
            out.writeByte(RfbConstants.MSG_C2S_SET_ENCODINGS)
            out.writeByte(0) // 1 byte padding
            out.writeShort(encodings.size)
            for (encoding in encodings) {
                out.writeInt(encoding)
            }
            out.flush()
        }
    }

    @Throws(IOException::class)
    private fun sendFramebufferUpdateRequestLocked(
        out: DataOutputStream,
        incremental: Boolean,
        x: Int,
        y: Int,
        w: Int,
        h: Int
    ) {
        out.writeByte(RfbConstants.MSG_C2S_FRAMEBUFFER_UPDATE_REQUEST)
        out.writeByte(if (incremental) 1 else 0)
        out.writeShort(x)
        out.writeShort(y)
        out.writeShort(w)
        out.writeShort(h)
        out.flush()
    }

    private suspend fun runServerReadLoop(
        dataIn: DataInputStream,
        dataOut: DataOutputStream,
        frameDecoder: VncFrameDecoder,
        cb: RemoteDisplayCallbacks
    ) {
        try {
            while (sessionScope.isActive && connectedFlag.get()) {
                val messageType = dataIn.readUnsignedByte()
                when (messageType) {
                    RfbConstants.MSG_S2C_FRAMEBUFFER_UPDATE -> {
                        dataIn.readUnsignedByte() // padding
                        val rectCount = dataIn.readUnsignedShort()
                        var desktopResized = false
                        for (i in 0 until rectCount) {
                            val rx = dataIn.readUnsignedShort()
                            val ry = dataIn.readUnsignedShort()
                            val rw = dataIn.readUnsignedShort()
                            val rh = dataIn.readUnsignedShort()
                            val encoding = dataIn.readInt()
                            if (frameDecoder.decodeRectangle(dataIn, rx, ry, rw, rh, encoding)) {
                                desktopResized = true
                                cb.onDesktopSizeChanged(frameDecoder.width, frameDecoder.height)
                            }
                        }
                        cb.onFramebufferUpdate(frameDecoder.snapshot())

                        // Pause/throttle framebuffer refresh requests while tab is in background
                        if (pausedState.value) {
                            pausedState.first { !it }
                            if (!connectedFlag.get()) break
                            synchronized(writeLock) {
                                sendFramebufferUpdateRequestLocked(
                                    dataOut,
                                    incremental = false,
                                    0,
                                    0,
                                    frameDecoder.width,
                                    frameDecoder.height
                                )
                            }
                        } else {
                            synchronized(writeLock) {
                                sendFramebufferUpdateRequestLocked(
                                    dataOut,
                                    incremental = !desktopResized,
                                    0,
                                    0,
                                    frameDecoder.width,
                                    frameDecoder.height
                                )
                            }
                        }
                    }

                    RfbConstants.MSG_S2C_SET_COLOUR_MAP_ENTRIES -> {
                        dataIn.readUnsignedByte() // padding
                        dataIn.readUnsignedShort() // first-colour
                        val numColors = dataIn.readUnsignedShort()
                        skipFully(dataIn, numColors.toLong() * 6L)
                    }

                    RfbConstants.MSG_S2C_BELL -> {
                        // Bell event ignored in silent graphical viewer
                    }

                    RfbConstants.MSG_S2C_SERVER_CUT_TEXT -> {
                        dataIn.readUnsignedByte()
                        dataIn.readUnsignedShort() // 3 bytes padding
                        val len = dataIn.readInt().coerceIn(0, MAX_CLIPBOARD_BYTES)
                        val bytes = ByteArray(len)
                        if (len > 0) dataIn.readFully(bytes)
                        if (autoSyncClipboard) {
                            val text = String(bytes, StandardCharsets.ISO_8859_1)
                            cb.onRemoteClipboard(text)
                        }
                    }

                    else -> throw IOException("Unknown RFB server message type: $messageType")
                }
            }
        } catch (_: EOFException) {
            if (!closedFlag.get()) {
                connectedFlag.set(false)
                cb.onDisconnected(TesshError.ViewerDisconnected)
            }
        } catch (_: SocketException) {
            if (!closedFlag.get()) {
                connectedFlag.set(false)
                cb.onDisconnected(TesshError.ViewerDisconnected)
            }
        } catch (_: IOException) {
            if (!closedFlag.get()) {
                connectedFlag.set(false)
                cb.onDisconnected(TesshError.ViewerDisconnected)
            }
        }
    }

    @Throws(IOException::class)
    private fun skipFully(dataIn: DataInputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(1024)
        while (remaining > 0) {
            val chunk = minOf(remaining, discard.size.toLong()).toInt()
            dataIn.readFully(discard, 0, chunk)
            remaining -= chunk
        }
    }

    companion object {
        private const val IO_BUFFER_SIZE = 32 * 1024
        private const val MAX_DESKTOP_NAME_BYTES = 64 * 1024
        private const val MAX_REASON_BYTES = 16 * 1024
        private const val MAX_CLIPBOARD_BYTES = 1024 * 1024
    }
}
