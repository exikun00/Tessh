package com.exikun00.tessh.domain.engine

import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteKeyCombo
import com.exikun00.tessh.domain.model.RemoteMouseAction
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.model.ViewerSessionState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface ViewerSessionManager {
    val sessions: StateFlow<Map<String, ViewerSessionState>>

    fun observeFrameBuffer(sessionId: String): StateFlow<ViewerFrameBuffer?>

    fun getSessionTelemetryCredentials(sessionId: String): AuthCredentials? = null

    suspend fun openSession(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        settings: AppSettings,
        parentHost: HostConfig? = null,
        parentCredentials: AuthCredentials? = null
    ): TesshResult<String>

    suspend fun closeSession(sessionId: String)

    suspend fun closeAllSessions()

    suspend fun setActiveSession(sessionId: String?)

    fun setInputMode(sessionId: String, mode: RemoteInputMode)

    fun setScaleMode(sessionId: String, mode: ViewerScaleMode)

    fun moveCursorRelative(
        sessionId: String,
        dxNormalized: Float,
        dyNormalized: Float,
        sensitivity: Float
    )

    fun moveCursorAbsolute(
        sessionId: String,
        xNormalized: Float,
        yNormalized: Float
    )

    suspend fun sendMouseAction(sessionId: String, action: RemoteMouseAction)

    suspend fun sendMouseActionAt(
        sessionId: String,
        action: RemoteMouseAction,
        xNormalized: Float,
        yNormalized: Float
    )

    suspend fun sendKeyEvent(sessionId: String, keyCode: RemoteKeyCode, pressed: Boolean)

    suspend fun sendKeyTap(
        sessionId: String,
        keyCode: RemoteKeyCode,
        modifiers: Set<RemoteKeyCode> = emptySet()
    )

    suspend fun sendText(sessionId: String, text: String)

    suspend fun sendKeyCombo(sessionId: String, combo: RemoteKeyCombo)

    suspend fun syncClipboardToRemote(sessionId: String, text: String)

    fun observeRemoteClipboard(): Flow<Pair<String, String>>

    fun markNetworkInterrupted()
}
