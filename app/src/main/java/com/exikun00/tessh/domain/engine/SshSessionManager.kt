package com.exikun00.tessh.domain.engine

import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.SshSessionState
import com.exikun00.tessh.domain.model.TesshResult
import kotlinx.coroutines.flow.StateFlow
import java.io.Closeable

interface SshTunnelHandle : Closeable {
    val localPort: Int
}

interface SshSessionManager {
    val sessions: StateFlow<Map<String, SshSessionState>>

    suspend fun openSession(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        settings: AppSettings,
        acceptNewHostKey: Boolean = false
    ): TesshResult<String>

    suspend fun sendInput(sessionId: String, bytes: ByteArray)

    suspend fun sendText(sessionId: String, text: String)

    suspend fun sendSnippet(sessionId: String, snippet: CommandSnippet)

    suspend fun resizeTerminal(
        sessionId: String,
        cols: Int,
        rows: Int,
        widthPx: Int = 0,
        heightPx: Int = 0
    )

    suspend fun reconnectSession(
        sessionId: String,
        credentials: AuthCredentials? = null
    ): TesshResult<Unit>

    suspend fun closeSession(sessionId: String)

    suspend fun closeAllSessions()

    suspend fun executeCommand(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        command: String,
        settings: AppSettings
    ): TesshResult<String>

    suspend fun executePooledCommand(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        command: String,
        settings: AppSettings
    ): TesshResult<String> = executeCommand(host, endpoint, credentials, command, settings)

    fun closePooledConnection(hostId: String) = Unit

    suspend fun openLocalPortForward(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        remoteHost: String,
        remotePort: Int,
        settings: AppSettings
    ): TesshResult<SshTunnelHandle>

    fun markNetworkInterrupted()
}
