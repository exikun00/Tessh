package com.exikun00.tessh.core.network.ssh

import com.exikun00.tessh.core.network.pty.AnsiTerminalEmulator
import com.exikun00.tessh.domain.logic.TerminalInputMapper
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.SshSessionState
import com.exikun00.tessh.domain.model.SshSessionStatus
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.engine.SessionServiceController
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.SshTunnelHandle
import com.exikun00.tessh.domain.repository.KnownHostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.service.SessionRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.IOUtils
import net.schmizz.sshj.connection.channel.direct.LocalPortForwarder
import net.schmizz.sshj.connection.channel.direct.Parameters
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.userauth.UserAuthException
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.Security
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SshSessionManagerImpl @Inject constructor(
    private val knownHostRepository: KnownHostRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionRegistry: SessionRegistry,
    private val sessionServiceController: SessionServiceController,
    private val terminalInputMapper: TerminalInputMapper
) : SshSessionManager {

    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _sessions = MutableStateFlow<Map<String, SshSessionState>>(emptyMap())
    override val sessions: StateFlow<Map<String, SshSessionState>> = _sessions.asStateFlow()

    private val activeSessions = ConcurrentHashMap<String, ManagedSshSession>()
    private val pooledClients = ConcurrentHashMap<String, PooledSshClient>()
    private val pooledLocks = ConcurrentHashMap<String, Mutex>()

    init {
        ensureBouncyCastleRegistered()
        sessionRegistry.registerDisconnectAllCallback(REGISTRY_KEY) {
            closeAllSessions()
        }
        sessionRegistry.registerNetworkInterruptedCallback(REGISTRY_KEY) {
            markNetworkInterrupted()
        }
    }

    override suspend fun openSession(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        settings: AppSettings,
        acceptNewHostKey: Boolean
    ): TesshResult<String> = withContext(Dispatchers.IO) {
        val sessionId = UUID.randomUUID().toString()
        val writeChannel = Channel<ByteArray>(capacity = WRITE_CHANNEL_CAPACITY)
        val emulator = AnsiTerminalEmulator(
            cols = DEFAULT_COLS,
            rows = DEFAULT_ROWS,
            maxScrollbackLines = settings.terminalScrollbackLines,
            responseWriter = { reply -> writeChannel.trySend(reply) }
        )

        val initialState = SshSessionState(
            sessionId = sessionId,
            hostId = host.id,
            hostName = host.name,
            sshUser = host.sshUser,
            effectiveIp = endpoint.ip,
            sshPort = endpoint.sshPort,
            effectiveViewerUri = endpoint.viewerUri,
            status = SshSessionStatus.CONNECTING,
            screenBuffer = emulator.snapshot(),
            error = null,
            connectedAt = null
        )

        val managed = ManagedSshSession(
            sessionId = sessionId,
            host = host,
            endpoint = endpoint,
            settings = settings,
            emulator = emulator,
            writeChannel = writeChannel,
            cols = DEFAULT_COLS,
            rows = DEFAULT_ROWS
        )

        activeSessions[sessionId] = managed
        publishState(sessionId, initialState)
        notifySessionServiceCount(settings.keepSessionsInBackground)

        val connectResult = establishInteractiveShell(
            managed = managed,
            credentials = credentials,
            settings = settings,
            acceptNewHostKey = acceptNewHostKey
        )

        when (connectResult) {
            is TesshResult.Success -> TesshResult.Success(sessionId)
            is TesshResult.Failure -> {
                // Remove failed initial session cleanly so tabs don't stay stuck on failed handshake
                cleanupManagedSession(managed, closeChannel = true)
                activeSessions.remove(sessionId)
                removeState(sessionId)
                notifySessionServiceCount(settings.keepSessionsInBackground)
                connectResult
            }
        }
    }

    override suspend fun sendInput(sessionId: String, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val managed = activeSessions[sessionId] ?: return
        try {
            if (bytes.size <= INPUT_CHUNK_SIZE) {
                managed.writeChannel.send(bytes)
            } else {
                val chunks = chunkInputBytes(bytes, INPUT_CHUNK_SIZE)
                for (index in chunks.indices) {
                    managed.writeChannel.send(chunks[index])
                    if (index < chunks.lastIndex) {
                        delay(CHUNK_PACING_DELAY_MS)
                    }
                }
            }
        } catch (_: ClosedSendChannelException) {
            // Session write channel closed while sending input
        }
    }

    override suspend fun sendText(sessionId: String, text: String) {
        if (text.isEmpty()) return
        sendInput(sessionId, text.toByteArray(Charsets.UTF_8))
    }

    override suspend fun sendSnippet(sessionId: String, snippet: CommandSnippet) {
        sendInput(sessionId, terminalInputMapper.mapSnippet(snippet))
    }

    override suspend fun resizeTerminal(
        sessionId: String,
        cols: Int,
        rows: Int,
        widthPx: Int,
        heightPx: Int
    ) {
        val managed = activeSessions[sessionId] ?: return
        val clampedCols = cols.coerceAtLeast(2)
        val clampedRows = rows.coerceAtLeast(2)
        if (managed.cols == clampedCols && managed.rows == clampedRows) return

        managed.cols = clampedCols
        managed.rows = clampedRows
        managed.emulator.resize(clampedCols, clampedRows)
        updateState(sessionId) { it.copy(screenBuffer = managed.emulator.snapshot()) }

        withContext(Dispatchers.IO) {
            runCatching {
                managed.shell?.changeWindowDimensions(clampedCols, clampedRows, widthPx, heightPx)
            }
        }
    }

    override suspend fun reconnectSession(
        sessionId: String,
        credentials: AuthCredentials?
    ): TesshResult<Unit> = withContext(Dispatchers.IO) {
        val managed = activeSessions[sessionId]
            ?: return@withContext TesshResult.Failure(TesshError.Unknown("Sesión SSH no encontrada"))

        val credsToUse = credentials
            ?: return@withContext TesshResult.Failure(TesshError.AuthenticationFailed)

        val latestSettings = runCatching { settingsRepository.getSettings() }
            .getOrDefault(managed.settings)
        managed.settings = latestSettings
        managed.emulator.setMaxScrollbackLines(latestSettings.terminalScrollbackLines)

        // Tear down only transport/jobs, preserving emulator & writeChannel
        cleanupManagedSession(managed, closeChannel = false)
        updateState(sessionId) {
            it.copy(
                status = SshSessionStatus.RECONNECTING,
                error = null,
                screenBuffer = managed.emulator.snapshot()
            )
        }

        val result = establishInteractiveShell(
            managed = managed,
            credentials = credsToUse,
            settings = latestSettings,
            acceptNewHostKey = false
        )

        if (result is TesshResult.Failure) {
            updateState(sessionId) {
                it.copy(
                    status = SshSessionStatus.DISCONNECTED,
                    error = result.error,
                    screenBuffer = managed.emulator.snapshot()
                )
            }
        }
        result
    }

    override suspend fun closeSession(sessionId: String) {
        withContext(Dispatchers.IO) {
            val managed = activeSessions.remove(sessionId)
            if (managed != null) {
                cleanupManagedSession(managed, closeChannel = true)
            }
            removeState(sessionId)
            val keep = runCatching { settingsRepository.getSettings().keepSessionsInBackground }
                .getOrDefault(true)
            notifySessionServiceCount(keep)
        }
    }

    override suspend fun closeAllSessions() {
        withContext(Dispatchers.IO) {
            val snapshot = activeSessions.values.toList()
            activeSessions.clear()
            for (managed in snapshot) {
                cleanupManagedSession(managed, closeChannel = true)
            }
            closeAllPooledConnections()
            _sessions.value = emptyMap()
            notifySessionServiceCount(keepInBackground = false)
        }
    }

    override suspend fun executeCommand(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        command: String,
        settings: AppSettings
    ): TesshResult<String> = withContext(Dispatchers.IO) {
        val client = createConfiguredClient(settings)
        val hostKeyVerifier = TofuHostKeyVerifier(
            knownHostRepository = knownHostRepository,
            strictHostKeyVerification = settings.strictHostKeyVerification,
            acceptNewHostKey = false
        )
        client.addHostKeyVerifier(hostKeyVerifier)

        try {
            connectAndAuthenticate(client, host, endpoint, credentials, settings)
            runExecOnClient(client, command, settings)
        } catch (t: Throwable) {
            TesshResult.Failure(mapThrowableToError(t, hostKeyVerifier))
        } finally {
            runCatching { client.disconnect() }
            runCatching { client.close() }
        }
    }

    override suspend fun executePooledCommand(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        command: String,
        settings: AppSettings
    ): TesshResult<String> = withContext(Dispatchers.IO) {
        val lock = pooledLocks.computeIfAbsent(host.id) { Mutex() }
        lock.withLock {
            val username = host.sshUser.ifBlank { "root" }
            val connectionKey = "${endpoint.ip}:${endpoint.sshPort}:$username"

            val existing = pooledClients[host.id]
            if (existing != null &&
                existing.key == connectionKey &&
                existing.client.isConnected &&
                existing.client.isAuthenticated
            ) {
                val reusedResult = runCatching {
                    runExecOnClient(existing.client, command, settings)
                }
                if (reusedResult.isSuccess) {
                    return@withLock reusedResult.getOrThrow()
                }
                // Stale connection -> tear down and reconnect once below
                pooledClients.remove(host.id)
                closeQuietly(existing.client)
            } else if (existing != null) {
                pooledClients.remove(host.id)
                closeQuietly(existing.client)
            }

            val client = createConfiguredClient(settings)
            val hostKeyVerifier = TofuHostKeyVerifier(
                knownHostRepository = knownHostRepository,
                strictHostKeyVerification = settings.strictHostKeyVerification,
                acceptNewHostKey = false
            )
            client.addHostKeyVerifier(hostKeyVerifier)

            try {
                connectAndAuthenticate(client, host, endpoint, credentials, settings)
                val execResult = runExecOnClient(client, command, settings)
                pooledClients[host.id] = PooledSshClient(key = connectionKey, client = client)
                execResult
            } catch (t: Throwable) {
                closeQuietly(client)
                TesshResult.Failure(mapThrowableToError(t, hostKeyVerifier))
            }
        }
    }

    override fun closePooledConnection(hostId: String) {
        pooledClients.remove(hostId)?.let { pooled ->
            closeQuietly(pooled.client)
        }
    }

    private fun closeAllPooledConnections() {
        val all = pooledClients.values.toList()
        pooledClients.clear()
        for (pooled in all) {
            closeQuietly(pooled.client)
        }
    }

    private fun closeQuietly(client: SSHClient) {
        runCatching { client.disconnect() }
        runCatching { client.close() }
    }

    private fun runExecOnClient(
        client: SSHClient,
        command: String,
        settings: AppSettings
    ): TesshResult<String> = client.startSession().use { session ->
        val cmd: Session.Command = session.exec(command)
        val stdout = IOUtils.readFully(cmd.inputStream).toString(Charsets.UTF_8.name())
        val stderr = IOUtils.readFully(cmd.errorStream).toString(Charsets.UTF_8.name())
        val timeoutSec = settings.connectionTimeoutSec.coerceAtLeast(3).toLong()
        cmd.join(timeoutSec, TimeUnit.SECONDS)
        val exitStatus = cmd.exitStatus
        if (exitStatus != null && exitStatus != 0) {
            val errorMsg = stderr.trim().ifBlank { stdout.trim() }
                .ifBlank { "El comando finalizó con código de salida $exitStatus" }
            TesshResult.Failure(TesshError.HypervisorCommandFailed(errorMsg))
        } else {
            TesshResult.Success(stdout)
        }
    }

    override suspend fun openLocalPortForward(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        remoteHost: String,
        remotePort: Int,
        settings: AppSettings
    ): TesshResult<SshTunnelHandle> = withContext(Dispatchers.IO) {
        val client = createConfiguredClient(settings)
        val hostKeyVerifier = TofuHostKeyVerifier(
            knownHostRepository = knownHostRepository,
            strictHostKeyVerification = settings.strictHostKeyVerification,
            acceptNewHostKey = false
        )
        client.addHostKeyVerifier(hostKeyVerifier)

        var serverSocket: ServerSocket? = null
        try {
            connectAndAuthenticate(client, host, endpoint, credentials, settings)

            serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            val localPort = serverSocket.localPort
            val params = Parameters("127.0.0.1", localPort, remoteHost, remotePort)
            val forwarder: LocalPortForwarder = client.newLocalPortForwarder(params, serverSocket)

            val forwardJob = managerScope.launch(Dispatchers.IO) {
                runCatching { forwarder.listen() }
            }

            val handle = object : SshTunnelHandle {
                override val localPort: Int = localPort

                override fun close() {
                    runCatching { forwarder.close() }
                    runCatching { serverSocket.close() }
                    forwardJob.cancel()
                    runCatching { client.disconnect() }
                    runCatching { client.close() }
                }
            }
            TesshResult.Success(handle)
        } catch (t: Throwable) {
            runCatching { serverSocket?.close() }
            runCatching { client.disconnect() }
            runCatching { client.close() }
            TesshResult.Failure(mapThrowableToError(t, hostKeyVerifier))
        }
    }

    override fun markNetworkInterrupted() {
        closeAllPooledConnections()
        for ((sessionId, managed) in activeSessions) {
            val current = _sessions.value[sessionId] ?: continue
            if (current.status == SshSessionStatus.CONNECTED ||
                current.status == SshSessionStatus.CONNECTING
            ) {
                // Close broken transport while keeping emulator scrollback & screen intact
                cleanupManagedSession(managed, closeChannel = false)
                updateState(sessionId) {
                    it.copy(
                        status = SshSessionStatus.RECONNECTING,
                        error = TesshError.HostUnreachable,
                        screenBuffer = managed.emulator.snapshot()
                    )
                }
            }
        }
    }

    private fun establishInteractiveShell(
        managed: ManagedSshSession,
        credentials: AuthCredentials,
        settings: AppSettings,
        acceptNewHostKey: Boolean
    ): TesshResult<Unit> {
        val client = createConfiguredClient(settings)
        val hostKeyVerifier = TofuHostKeyVerifier(
            knownHostRepository = knownHostRepository,
            strictHostKeyVerification = settings.strictHostKeyVerification,
            acceptNewHostKey = acceptNewHostKey
        )
        client.addHostKeyVerifier(hostKeyVerifier)

        return try {
            connectAndAuthenticate(client, managed.host, managed.endpoint, credentials, settings)

            val session = client.startSession()
            session.allocatePTY(
                TERM_TYPE,
                managed.cols,
                managed.rows,
                0,
                0,
                emptyMap()
            )
            val shell = session.startShell()

            managed.client = client
            managed.session = session
            managed.shell = shell

            updateState(managed.sessionId) {
                it.copy(
                    status = SshSessionStatus.CONNECTED,
                    error = null,
                    connectedAt = System.currentTimeMillis(),
                    screenBuffer = managed.emulator.snapshot()
                )
            }

            startIoLoops(managed, shell)
            TesshResult.Success(Unit)
        } catch (t: Throwable) {
            runCatching { client.disconnect() }
            runCatching { client.close() }
            TesshResult.Failure(mapThrowableToError(t, hostKeyVerifier))
        }
    }

    private fun startIoLoops(managed: ManagedSshSession, shell: Session.Shell) {
        val sessionId = managed.sessionId

        managed.writeJob = managerScope.launch(Dispatchers.IO) {
            val outputStream = shell.outputStream
            try {
                for (chunk in managed.writeChannel) {
                    if (!isActive || !shell.isOpen) break
                    outputStream.write(chunk)
                    outputStream.flush()
                }
            } catch (_: CancellationException) {
                // Expected on close/reconnect
            } catch (_: IOException) {
                // Handled by read loop / disconnect state
            }
        }

        managed.readJob = managerScope.launch(Dispatchers.IO) {
            val inputStream = shell.inputStream
            val buffer = ByteArray(READ_BUFFER_SIZE)
            var lastEmitMs = 0L
            var syncOutputStartedAtMs = 0L
            var syncFlushJob: Job? = null
            try {
                while (isActive && shell.isOpen) {
                    val bytesRead = inputStream.read(buffer)
                    if (bytesRead < 0) break
                    if (bytesRead > 0) {
                        managed.emulator.processBytes(buffer, bytesRead)
                        val now = System.currentTimeMillis()
                        if (managed.emulator.isSynchronizedOutput()) {
                            if (syncOutputStartedAtMs == 0L) {
                                syncOutputStartedAtMs = now
                            }
                            if (now - syncOutputStartedAtMs >= SYNC_OUTPUT_MAX_HOLD_MS) {
                                syncFlushJob?.cancel()
                                syncFlushJob = null
                                syncOutputStartedAtMs = now
                                lastEmitMs = now
                                updateState(sessionId) {
                                    it.copy(screenBuffer = managed.emulator.snapshot())
                                }
                            } else if (syncFlushJob == null || !syncFlushJob.isActive) {
                                syncFlushJob = launch {
                                    delay(SYNC_OUTPUT_MAX_HOLD_MS)
                                    updateState(sessionId) {
                                        it.copy(screenBuffer = managed.emulator.snapshot())
                                    }
                                }
                            }
                        } else {
                            val exitedSync = syncOutputStartedAtMs != 0L
                            if (exitedSync) {
                                syncFlushJob?.cancel()
                                syncFlushJob = null
                                syncOutputStartedAtMs = 0L
                            }
                            if (exitedSync || now - lastEmitMs >= SNAPSHOT_THROTTLE_MS || inputStream.available() == 0) {
                                lastEmitMs = now
                                updateState(sessionId) {
                                    it.copy(screenBuffer = managed.emulator.snapshot())
                                }
                            }
                        }
                    }
                }
                syncFlushJob?.cancel()
                syncFlushJob = null
                // Flush final snapshot
                updateState(sessionId) {
                    it.copy(screenBuffer = managed.emulator.snapshot())
                }
                // Transition to DISCONNECTED if still tracked and wasn't explicitly reconnecting
                if (activeSessions.containsKey(sessionId)) {
                    updateState(sessionId) { current ->
                        if (current.status == SshSessionStatus.CONNECTED) {
                            current.copy(status = SshSessionStatus.DISCONNECTED)
                        } else {
                            current
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Expected on close/reconnect
            } catch (e: IOException) {
                if (activeSessions.containsKey(sessionId)) {
                    updateState(sessionId) { current ->
                        if (current.status == SshSessionStatus.CONNECTED) {
                            current.copy(
                                status = SshSessionStatus.DISCONNECTED,
                                error = TesshError.HostUnreachable,
                                screenBuffer = managed.emulator.snapshot()
                            )
                        } else {
                            current
                        }
                    }
                }
            } finally {
                syncFlushJob?.cancel()
            }
        }
    }

    private fun createConfiguredClient(settings: AppSettings): SSHClient {
        val config = DefaultConfig().apply {
            keepAliveProvider = KeepAliveProvider.KEEP_ALIVE
        }
        val timeoutMs = settings.connectionTimeoutSec.coerceAtLeast(1) * 1000
        return SSHClient(config).apply {
            connectTimeout = timeoutMs
            timeout = timeoutMs
        }
    }

    private fun connectAndAuthenticate(
        client: SSHClient,
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        settings: AppSettings
    ) {
        client.connect(endpoint.ip, endpoint.sshPort)

        if (settings.sshKeepAliveIntervalSec > 0) {
            client.connection.keepAlive.keepAliveInterval = settings.sshKeepAliveIntervalSec
        }

        val username = host.sshUser.ifBlank { "root" }
        when (credentials) {
            is AuthCredentials.Password -> {
                val passwordCopy = credentials.password.copyOf()
                try {
                    client.authPassword(username, passwordCopy)
                } finally {
                    passwordCopy.fill('\u0000')
                }
            }

            is AuthCredentials.SshKey -> {
                val keyProvider = InMemoryKeyLoader.loadKeyProvider(client, credentials)
                client.authPublickey(username, keyProvider)
            }

            AuthCredentials.None -> {
                client.authPassword(username, charArrayOf())
            }
        }
    }

    private fun cleanupManagedSession(managed: ManagedSshSession, closeChannel: Boolean) {
        managed.readJob?.cancel()
        managed.writeJob?.cancel()
        managed.readJob = null
        managed.writeJob = null

        if (closeChannel) {
            managed.writeChannel.close()
        }

        runCatching { managed.shell?.close() }
        runCatching { managed.session?.close() }
        runCatching { managed.client?.disconnect() }
        runCatching { managed.client?.close() }

        managed.shell = null
        managed.session = null
        managed.client = null
    }

    private fun publishState(sessionId: String, state: SshSessionState) {
        _sessions.update { current -> current + (sessionId to state) }
    }

    private fun updateState(sessionId: String, transform: (SshSessionState) -> SshSessionState) {
        _sessions.update { current ->
            val existing = current[sessionId] ?: return@update current
            current + (sessionId to transform(existing))
        }
    }

    private fun removeState(sessionId: String) {
        _sessions.update { current -> current - sessionId }
    }

    private fun notifySessionServiceCount(keepInBackground: Boolean) {
        val sshCount = activeSessions.size
        sessionRegistry.updateSshSessionCount(sshCount)
        sessionServiceController.onActiveSessionsChanged(
            sshCount = sshCount,
            viewerCount = sessionRegistry.viewerSessionCount.value,
            keepInBackground = keepInBackground
        )
    }

    private fun mapThrowableToError(
        throwable: Throwable,
        verifier: TofuHostKeyVerifier
    ): TesshError {
        verifier.hostKeyChangedError?.let { return it }

        val root = unwrapCause(throwable)
        return when {
            root is SocketTimeoutException || throwable is SocketTimeoutException ->
                TesshError.ConnectionTimeout

            root is ConnectException ||
                root is UnknownHostException ||
                root is NoRouteToHostException ->
                TesshError.HostUnreachable

            throwable is UserAuthException || root is UserAuthException ->
                TesshError.AuthenticationFailed

            throwable is TransportException -> {
                val msg = throwable.message.orEmpty()
                if (msg.contains("verify", ignoreCase = true) && verifier.hostKeyChangedError != null) {
                    verifier.hostKeyChangedError!!
                } else if (msg.contains("timeout", ignoreCase = true)) {
                    TesshError.ConnectionTimeout
                } else {
                    TesshError.HostUnreachable
                }
            }

            else -> TesshError.Unknown(root.message ?: throwable.message ?: "Error de conexión SSH")
        }
    }

    private fun unwrapCause(throwable: Throwable): Throwable {
        var current = throwable
        while (current.cause != null && current.cause !== current) {
            current = current.cause!!
        }
        return current
    }

    private fun ensureBouncyCastleRegistered() {
        val existing = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
        if (existing == null || existing !is BouncyCastleProvider) {
            Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
            Security.addProvider(BouncyCastleProvider())
        }
    }

    private data class PooledSshClient(
        val key: String,
        val client: SSHClient
    )

    private class ManagedSshSession(
        val sessionId: String,
        val host: HostConfig,
        val endpoint: ResolvedEndpoint,
        @Volatile var settings: AppSettings,
        val emulator: AnsiTerminalEmulator,
        val writeChannel: Channel<ByteArray>,
        @Volatile var cols: Int,
        @Volatile var rows: Int,
        @Volatile var client: SSHClient? = null,
        @Volatile var session: Session? = null,
        @Volatile var shell: Session.Shell? = null,
        @Volatile var readJob: Job? = null,
        @Volatile var writeJob: Job? = null
    )

    companion object {
        private const val REGISTRY_KEY = "ssh_session_manager"
        private const val TERM_TYPE = "xterm-256color"
        private const val DEFAULT_COLS = 80
        private const val DEFAULT_ROWS = 24
        private const val READ_BUFFER_SIZE = 8192
        private const val WRITE_CHANNEL_CAPACITY = 256
        private const val SNAPSHOT_THROTTLE_MS = 16L
        private const val SYNC_OUTPUT_MAX_HOLD_MS = 150L
        private const val INPUT_CHUNK_SIZE = 512
        private const val CHUNK_PACING_DELAY_MS = 4L
    }
}

internal fun chunkInputBytes(bytes: ByteArray, chunkSize: Int = 512): List<ByteArray> {
    require(chunkSize > 0) { "chunkSize must be positive" }
    if (bytes.isEmpty()) return emptyList()
    if (bytes.size <= chunkSize) return listOf(bytes.copyOf())

    val chunkCount = (bytes.size + chunkSize - 1) / chunkSize
    val result = ArrayList<ByteArray>(chunkCount)
    var offset = 0
    while (offset < bytes.size) {
        val end = minOf(offset + chunkSize, bytes.size)
        result.add(bytes.copyOfRange(offset, end))
        offset = end
    }
    return result
}
