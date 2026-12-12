package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerProtocol
import java.io.Closeable
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Connection parameters passed to a [RemoteDisplaySession] implementation.
 *
 * The caller owns [password] and is responsible for zeroing it once [RemoteDisplaySession.connect]
 * returns.
 */
data class RemoteDisplayConfig(
    val host: String,
    val port: Int,
    val protocol: ViewerProtocol,
    val effectiveUri: String,
    val password: CharArray? = null,
    val connectionTimeoutSec: Int = 10,
    val isTunneled: Boolean = false,
    val autoSyncClipboard: Boolean = true,
    val useTls: Boolean = false
) {
    fun clearSecrets() {
        password?.fill('\u0000')
    }
}

/**
 * Callbacks invoked by a [RemoteDisplaySession] on protocol lifecycle and rendering events.
 */
interface RemoteDisplayCallbacks {
    fun onConnected(width: Int, height: Int, desktopName: String)
    fun onFramebufferUpdate(frameBuffer: ViewerFrameBuffer)
    fun onDesktopSizeChanged(width: Int, height: Int)
    fun onRemoteClipboard(text: String)
    fun onDisconnected(error: TesshError? = null)
    fun onError(error: TesshError)
}

/**
 * Protocol-agnostic remote graphical display session (implemented by VNC RFB 3.8 and SPICE).
 */
interface RemoteDisplaySession : Closeable {
    val protocol: ViewerProtocol
    val isConnected: Boolean

    suspend fun connect(
        config: RemoteDisplayConfig,
        callbacks: RemoteDisplayCallbacks
    ): TesshResult<Unit>

    /**
     * Pauses or resumes framebuffer refresh requests (used to throttle background tabs).
     */
    fun setPaused(paused: Boolean)

    suspend fun requestFullUpdate()

    suspend fun sendPointerEvent(x: Int, y: Int, buttonMask: Int)

    suspend fun sendKeyEvent(
        keyCode: RemoteKeyCode?,
        keySym: Int,
        xtScancode: Int,
        pressed: Boolean
    )

    suspend fun sendKeySym(keySym: Int, pressed: Boolean)

    suspend fun sendXtScancode(scancode: Int, pressed: Boolean)

    suspend fun sendClientClipboard(text: String)

    override fun close()
}

/**
 * Factory selecting the appropriate [RemoteDisplaySession] implementation from a viewer URI.
 */
interface RemoteDisplayClientFactory {
    fun createForUri(viewerUri: String): TesshResult<RemoteDisplaySession>
    fun createForProtocol(protocol: ViewerProtocol): RemoteDisplaySession
}

@Singleton
class DefaultRemoteDisplayClientFactory @Inject constructor(
    private val spiceNativeBridge: SpiceNativeBridge
) : RemoteDisplayClientFactory {

    override fun createForUri(viewerUri: String): TesshResult<RemoteDisplaySession> {
        val protocol = EndpointResolver.parseViewerScheme(viewerUri)
            ?: return TesshResult.Failure(TesshError.UnsupportedViewerScheme)
        return TesshResult.Success(createForProtocol(protocol))
    }

    override fun createForProtocol(protocol: ViewerProtocol): RemoteDisplaySession = when (protocol) {
        ViewerProtocol.VNC -> VncDisplayClient()
        ViewerProtocol.SPICE -> SpiceDisplayClient(spiceNativeBridge)
    }
}
