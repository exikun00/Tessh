package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerProtocol
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SPICE v2 (`REDQ`) remote display client supporting both `spice://` (TCP) and `spice+tls://` (TLS).
 *
 * Uses [SpiceNativeBridge] (`libspice-client-glib`) when native JNI binaries are bundled; otherwise
 * transparently delegates to [PureKotlinSpiceClient] so SPICE works out of the box with zero
 * `.so` dependency errors.
 */
class SpiceDisplayClient(
    private val nativeBridge: SpiceNativeBridge,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pureClientFactory: () -> RemoteDisplaySession = {
        PureKotlinSpiceClient(ioDispatcher = ioDispatcher)
    }
) : RemoteDisplaySession {

    override val protocol: ViewerProtocol = ViewerProtocol.SPICE

    private val connectedFlag = AtomicBoolean(false)
    override val isConnected: Boolean
        get() = pureDelegate?.isConnected ?: connectedFlag.get()

    private val closedFlag = AtomicBoolean(false)
    private val frameSequence = AtomicLong(0L)
    private var nativeHandle: Long = 0L
    private var pureDelegate: RemoteDisplaySession? = null
    private var fbWidth: Int = 0
    private var fbHeight: Int = 0
    private var autoSyncClipboard: Boolean = true

    override suspend fun connect(
        config: RemoteDisplayConfig,
        callbacks: RemoteDisplayCallbacks
    ): TesshResult<Unit> = withContext(ioDispatcher) {
        if (closedFlag.get()) {
            return@withContext TesshResult.Failure(TesshError.ViewerDisconnected)
        }

        if (!nativeBridge.isNativeLibraryLoaded) {
            val delegate = pureClientFactory()
            pureDelegate = delegate
            val result = delegate.connect(config, callbacks)
            if (result is TesshResult.Success) {
                connectedFlag.set(true)
            } else {
                delegate.close()
                pureDelegate = null
            }
            return@withContext result
        }

        autoSyncClipboard = config.autoSyncClipboard
        val nativeCallback = object : SpiceNativeCallback {
            override fun onMainChannelConnected(desktopName: String) {
                connectedFlag.set(true)
                callbacks.onConnected(
                    width = fbWidth.coerceAtLeast(1),
                    height = fbHeight.coerceAtLeast(1),
                    desktopName = desktopName.ifBlank { config.host }
                )
            }

            override fun onDisplayPrimaryCreated(width: Int, height: Int) {
                fbWidth = width.coerceAtLeast(1)
                fbHeight = height.coerceAtLeast(1)
                callbacks.onDesktopSizeChanged(fbWidth, fbHeight)
            }

            override fun onDisplayAreaInvalidated(width: Int, height: Int, argbPixels: IntArray) {
                fbWidth = width.coerceAtLeast(1)
                fbHeight = height.coerceAtLeast(1)
                val seq = frameSequence.incrementAndGet()
                callbacks.onFramebufferUpdate(
                    ViewerFrameBuffer(
                        width = fbWidth,
                        height = fbHeight,
                        pixels = argbPixels.copyOf(),
                        sequence = seq
                    )
                )
            }

            override fun onCursorShapeChanged(width: Int, height: Int, hotSpotX: Int, hotSpotY: Int) {
                // Virtual cursor rendering is managed by RemoteInputController overlay
            }

            override fun onVdagentClipboardReceived(text: String) {
                if (autoSyncClipboard) {
                    callbacks.onRemoteClipboard(text)
                }
            }

            override fun onDisconnected(reason: String?) {
                connectedFlag.set(false)
                if (!closedFlag.get()) {
                    val error = if (reason.isNullOrBlank()) {
                        TesshError.ViewerDisconnected
                    } else {
                        TesshError.Unknown(reason)
                    }
                    callbacks.onDisconnected(error)
                }
            }

            override fun onError(code: Int, message: String) {
                connectedFlag.set(false)
                callbacks.onError(mapNativeError(code, message))
            }
        }

        val handle = nativeBridge.createSession(
            host = config.host,
            port = config.port,
            password = config.password,
            timeoutSec = config.connectionTimeoutSec.coerceAtLeast(1),
            callback = nativeCallback
        )
        if (handle == 0L) {
            val error = TesshError.Unknown("No se pudo inicializar la sesión nativa SPICE")
            callbacks.onError(error)
            return@withContext TesshResult.Failure(error)
        }
        nativeHandle = handle

        val resultCode = nativeBridge.connect(handle)
        if (resultCode != JniSpiceNativeBridge.RESULT_OK) {
            val error = mapNativeError(resultCode, "Error al conectar con el servidor SPICE")
            close()
            callbacks.onError(error)
            return@withContext TesshResult.Failure(error)
        }

        connectedFlag.set(true)
        TesshResult.Success(Unit)
    }

    override fun setPaused(paused: Boolean) {
        val delegate = pureDelegate
        if (delegate != null) {
            delegate.setPaused(paused)
            return
        }
        val handle = nativeHandle
        if (handle != 0L && connectedFlag.get()) {
            nativeBridge.setDisplayPaused(handle, paused)
        }
    }

    override suspend fun requestFullUpdate() = withContext(ioDispatcher) {
        val delegate = pureDelegate
        if (delegate != null) {
            delegate.requestFullUpdate()
            return@withContext
        }
        val handle = nativeHandle
        if (handle != 0L && connectedFlag.get()) {
            nativeBridge.requestDisplayUpdate(handle)
        }
    }

    override suspend fun sendPointerEvent(x: Int, y: Int, buttonMask: Int) = withContext(ioDispatcher) {
        val delegate = pureDelegate
        if (delegate != null) {
            delegate.sendPointerEvent(x, y, buttonMask)
            return@withContext
        }
        val handle = nativeHandle
        if (handle != 0L && connectedFlag.get()) {
            val clampedX = if (fbWidth > 0) x.coerceIn(0, fbWidth - 1) else x.coerceAtLeast(0)
            val clampedY = if (fbHeight > 0) y.coerceIn(0, fbHeight - 1) else y.coerceAtLeast(0)
            nativeBridge.sendPointerPosition(handle, clampedX, clampedY, buttonMask)
        }
    }

    override suspend fun sendKeyEvent(
        keyCode: RemoteKeyCode?,
        keySym: Int,
        xtScancode: Int,
        pressed: Boolean
    ) {
        val delegate = pureDelegate
        if (delegate != null) {
            delegate.sendKeyEvent(keyCode, keySym, xtScancode, pressed)
            return
        }
        sendXtScancode(xtScancode, pressed)
    }

    override suspend fun sendKeySym(keySym: Int, pressed: Boolean) {
        val delegate = pureDelegate
        if (delegate != null) {
            delegate.sendKeySym(keySym, pressed)
            return
        }
        // SPICE Inputs channel uses PC/XT scancodes rather than X11 KeySyms.
    }

    override suspend fun sendXtScancode(scancode: Int, pressed: Boolean) = withContext(ioDispatcher) {
        val delegate = pureDelegate
        if (delegate != null) {
            delegate.sendXtScancode(scancode, pressed)
            return@withContext
        }
        val handle = nativeHandle
        if (handle != 0L && connectedFlag.get() && scancode != 0) {
            nativeBridge.sendKeyScancode(handle, scancode, pressed)
        }
    }

    override suspend fun sendClientClipboard(text: String) = withContext(ioDispatcher) {
        val delegate = pureDelegate
        if (delegate != null) {
            delegate.sendClientClipboard(text)
            return@withContext
        }
        val handle = nativeHandle
        if (handle != 0L && connectedFlag.get()) {
            nativeBridge.sendVdagentClipboard(handle, text)
        }
    }

    override fun close() {
        if (!closedFlag.compareAndSet(false, true)) return
        connectedFlag.set(false)
        val delegate = pureDelegate
        pureDelegate = null
        if (delegate != null) {
            runCatching { delegate.close() }
        }
        val handle = nativeHandle
        nativeHandle = 0L
        if (handle != 0L) {
            nativeBridge.disconnect(handle)
            nativeBridge.destroySession(handle)
        }
    }

    private fun mapNativeError(code: Int, message: String): TesshError = when (code) {
        JniSpiceNativeBridge.ERR_AUTH_FAILED -> TesshError.AuthenticationFailed
        JniSpiceNativeBridge.ERR_TIMEOUT -> TesshError.ConnectionTimeout
        JniSpiceNativeBridge.ERR_UNREACHABLE -> TesshError.HostUnreachable
        else -> TesshError.Unknown(message.ifBlank { "Error SPICE ($code)" })
    }
}
