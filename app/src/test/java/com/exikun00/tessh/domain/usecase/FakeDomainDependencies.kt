package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.RemotePowerEngine
import com.exikun00.tessh.domain.engine.SessionServiceController
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.SshTunnelHandle
import com.exikun00.tessh.domain.engine.ViewerSessionManager
import com.exikun00.tessh.domain.engine.WolEngine
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteKeyCombo
import com.exikun00.tessh.domain.model.RemoteMouseAction
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.model.SshSessionState
import com.exikun00.tessh.domain.model.SshSessionStatus
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerProtocol
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.model.ViewerSessionState
import com.exikun00.tessh.domain.model.ViewerSessionStatus
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.KnownHostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.domain.repository.SnippetRepository
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.GeneratedSshKeyPair
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.security.SshKeyGenerator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.util.UUID

class FakeHostRepository(initialHosts: List<HostConfig> = emptyList()) : HostRepository {
    private val hosts = MutableStateFlow(initialHosts.associateBy { it.id })

    override fun observeHosts(): Flow<List<HostConfig>> = hosts.map { it.values.toList() }

    override fun observeHost(hostId: String): Flow<HostConfig?> = hosts.map { it[hostId] }

    override suspend fun getHostById(hostId: String): HostConfig? = hosts.value[hostId]

    override suspend fun findHostByNameOrIp(query: String): HostConfig? =
        hosts.value.values.firstOrNull {
            it.name.equals(query, ignoreCase = true) || it.primaryIp.equals(query, ignoreCase = true)
        }

    override suspend fun saveHost(host: HostConfig) {
        hosts.update { it + (host.id to host) }
    }

    override suspend fun deleteHost(hostId: String) {
        hosts.update { it - hostId }
    }

    override suspend fun updateActiveAddressIndex(hostId: String, activeAddressIndex: Int) {
        hosts.update { map ->
            val existing = map[hostId] ?: return@update map
            map + (hostId to existing.copy(activeAddressIndex = activeAddressIndex))
        }
    }

    override suspend fun updateHostAuth(hostId: String, authType: AuthType, authKeyId: String?) {
        hosts.update { map ->
            val existing = map[hostId] ?: return@update map
            map + (hostId to existing.copy(authType = authType, authKeyId = authKeyId))
        }
    }
}

class FakeSnippetRepository(
    initial: List<CommandSnippet> = listOf(
        CommandSnippet("1", "clear", "clear"),
        CommandSnippet("2", "htop", "htop"),
        CommandSnippet("3", "ls", "ls -la")
    )
) : SnippetRepository {
    private val snippets = MutableStateFlow(initial)

    override fun observeSnippets(): Flow<List<CommandSnippet>> = snippets

    override suspend fun addSnippet(label: String, command: String): CommandSnippet {
        val item = CommandSnippet(UUID.randomUUID().toString(), label, command)
        snippets.update { it + item }
        return item
    }

    override suspend fun deleteSnippet(snippetId: String) {
        snippets.update { list -> list.filterNot { it.id == snippetId } }
    }
}

class FakeSshKeyRepository : SshKeyRepository {
    private val records = MutableStateFlow<Map<String, SshKeyRecord>>(emptyMap())
    private val aliases = mutableMapOf<String, String>()

    override fun observeKeys(): Flow<List<SshKeyRecord>> = records.map { it.values.toList() }

    override suspend fun getKeyById(keyId: String): SshKeyRecord? = records.value[keyId]

    override suspend fun getPrivateKeyAlias(keyId: String): String? = aliases[keyId]

    override suspend fun saveKey(record: SshKeyRecord, encryptedPrivateKeyAlias: String) {
        aliases[record.id] = encryptedPrivateKeyAlias
        records.update { it + (record.id to record) }
    }

    override suspend fun deleteKey(keyId: String) {
        aliases.remove(keyId)
        records.update { it - keyId }
    }
}

class FakeKnownHostRepository(initial: List<KnownHost> = emptyList()) : KnownHostRepository {
    private val map = MutableStateFlow(initial.associateBy { it.hostAndPort })

    override fun observeKnownHosts(): Flow<List<KnownHost>> = map.map { it.values.toList() }

    override suspend fun getKnownHost(hostAndPort: String): KnownHost? = map.value[hostAndPort]

    override suspend fun saveKnownHost(knownHost: KnownHost) {
        map.update { it + (knownHost.hostAndPort to knownHost) }
    }

    override suspend fun deleteKnownHost(hostAndPort: String) {
        map.update { it - hostAndPort }
    }

    override suspend fun clearAll() {
        map.value = emptyMap()
    }
}

class FakeSettingsRepository(initial: AppSettings = AppSettings()) : SettingsRepository {
    private val state = MutableStateFlow(initial)

    override fun observeSettings(): Flow<AppSettings> = state

    override suspend fun getSettings(): AppSettings = state.value

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        state.update(transform)
    }

    override suspend fun resetToDefaults() {
        state.value = AppSettings()
    }
}

class FakeSecureVault : SecureVault {
    val passwords = mutableMapOf<String, String>()
    val privateKeys = mutableMapOf<String, ByteArray>()

    override suspend fun storeHostPassword(hostId: String, password: CharArray) {
        passwords[hostId] = String(password)
    }

    override suspend fun getHostPassword(hostId: String): CharArray? =
        passwords[hostId]?.toCharArray()

    override suspend fun hasHostPassword(hostId: String): Boolean = passwords.containsKey(hostId)

    override suspend fun deleteHostPassword(hostId: String) {
        passwords.remove(hostId)
    }

    override suspend fun storePrivateKey(alias: String, privateKeyBytes: ByteArray) {
        privateKeys[alias] = privateKeyBytes.copyOf()
    }

    override suspend fun getPrivateKey(alias: String): ByteArray? =
        privateKeys[alias]?.copyOf()

    override suspend fun deletePrivateKey(alias: String) {
        privateKeys.remove(alias)
    }
}

class FakeSshKeyGenerator : SshKeyGenerator {
    override suspend fun generateKeyPair(
        name: String,
        algorithm: SshKeyAlgorithm
    ): GeneratedSshKeyPair {
        val id = UUID.randomUUID().toString()
        val record = SshKeyRecord(
            id = id,
            name = name,
            algorithm = algorithm,
            publicKeyOpenSsh = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAFakeKey $name",
            fingerprintSha256 = "SHA256:FakeFingerprint$id"
        )
        return GeneratedSshKeyPair(record, "PRIVATE_KEY_MATERIAL".toByteArray())
    }
}

class FakeSshSessionManager : SshSessionManager {
    private val _sessions = MutableStateFlow<Map<String, SshSessionState>>(emptyMap())
    override val sessions: StateFlow<Map<String, SshSessionState>> = _sessions.asStateFlow()

    var openCallCount = 0
    var closeCallCount = 0
    var nextOpenResult: TesshResult<String>? = null
    var nextReconnectResult: TesshResult<Unit>? = null
    var lastOpenedCredentialsPassword: String? = null
    var lastOpenedKeyId: String? = null
    var lastAcceptNewHostKey: Boolean = false
    val reconnectCalls = mutableListOf<Pair<String, String?>>()
    val sentInputs = mutableListOf<Pair<String, ByteArray>>()

    override suspend fun openSession(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        settings: AppSettings,
        acceptNewHostKey: Boolean
    ): TesshResult<String> {
        openCallCount++
        lastAcceptNewHostKey = acceptNewHostKey
        when (credentials) {
            is AuthCredentials.Password -> lastOpenedCredentialsPassword = String(credentials.password)
            is AuthCredentials.SshKey -> lastOpenedKeyId = credentials.keyId
            AuthCredentials.None -> Unit
        }
        val override = nextOpenResult
        if (override != null) {
            nextOpenResult = null
            if (override is TesshResult.Success) {
                addSession(override.data, host, endpoint)
            }
            return override
        }
        val sessionId = "ssh-${host.id}-$openCallCount"
        addSession(sessionId, host, endpoint)
        return TesshResult.Success(sessionId)
    }

    private fun addSession(sessionId: String, host: HostConfig, endpoint: ResolvedEndpoint) {
        _sessions.update {
            it + (
                sessionId to SshSessionState(
                    sessionId = sessionId,
                    hostId = host.id,
                    hostName = host.name,
                    sshUser = host.sshUser,
                    effectiveIp = endpoint.ip,
                    sshPort = endpoint.sshPort,
                    effectiveViewerUri = endpoint.viewerUri,
                    status = SshSessionStatus.CONNECTED
                )
            )
        }
    }

    override suspend fun sendInput(sessionId: String, bytes: ByteArray) {
        sentInputs += sessionId to bytes.copyOf()
    }

    override suspend fun sendText(sessionId: String, text: String) {
        sentInputs += sessionId to text.toByteArray()
    }

    override suspend fun sendSnippet(sessionId: String, snippet: CommandSnippet) {
        sentInputs += sessionId to "${snippet.command}\n".toByteArray()
    }

    override suspend fun resizeTerminal(
        sessionId: String,
        cols: Int,
        rows: Int,
        widthPx: Int,
        heightPx: Int
    ) = Unit

    override suspend fun reconnectSession(
        sessionId: String,
        credentials: AuthCredentials?
    ): TesshResult<Unit> {
        if (credentials == null) {
            return TesshResult.Failure(TesshError.AuthenticationFailed)
        }
        val desc = when (credentials) {
            is AuthCredentials.Password -> "password:${String(credentials.password)}"
            is AuthCredentials.SshKey -> "key:${credentials.keyId}"
            AuthCredentials.None -> "none"
        }
        reconnectCalls += sessionId to desc
        val override = nextReconnectResult
        if (override != null) {
            nextReconnectResult = null
            return override
        }
        _sessions.update { map ->
            val current = map[sessionId] ?: return@update map
            map + (sessionId to current.copy(status = SshSessionStatus.CONNECTED, error = null))
        }
        return TesshResult.Success(Unit)
    }

    override suspend fun closeSession(sessionId: String) {
        closeCallCount++
        _sessions.update { it - sessionId }
    }

    override suspend fun closeAllSessions() {
        _sessions.value = emptyMap()
    }

    override suspend fun executeCommand(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        command: String,
        settings: AppSettings
    ): TesshResult<String> = TesshResult.Success("")

    override suspend fun openLocalPortForward(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        remoteHost: String,
        remotePort: Int,
        settings: AppSettings
    ): TesshResult<SshTunnelHandle> = TesshResult.Failure(TesshError.Unknown("Not implemented in fake"))

    override fun markNetworkInterrupted() = Unit
}

class FakeViewerSessionManager : ViewerSessionManager {
    private val _sessions = MutableStateFlow<Map<String, ViewerSessionState>>(emptyMap())
    override val sessions: StateFlow<Map<String, ViewerSessionState>> = _sessions.asStateFlow()

    private val frameBuffers = mutableMapOf<String, MutableStateFlow<ViewerFrameBuffer?>>()
    private val remoteClipboard = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)

    var openCallCount = 0
    var closeCallCount = 0
    var nextOpenResult: TesshResult<String>? = null
    val sentKeyTaps = mutableListOf<Triple<String, RemoteKeyCode, Set<RemoteKeyCode>>>()
    val sentKeyEvents = mutableListOf<Triple<String, RemoteKeyCode, Boolean>>()
    val sentTexts = mutableListOf<Pair<String, String>>()
    val sentCombos = mutableListOf<Pair<String, RemoteKeyCombo>>()
    val sentMouseActions = mutableListOf<Pair<String, RemoteMouseAction>>()

    fun setSessionStatus(sessionId: String, status: ViewerSessionStatus) {
        _sessions.update { map ->
            val current = map[sessionId] ?: return@update map
            map + (sessionId to current.copy(status = status))
        }
    }

    override fun observeFrameBuffer(sessionId: String): StateFlow<ViewerFrameBuffer?> =
        frameBuffers.getOrPut(sessionId) { MutableStateFlow(null) }.asStateFlow()

    override suspend fun openSession(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        settings: AppSettings,
        parentHost: HostConfig?,
        parentCredentials: AuthCredentials?
    ): TesshResult<String> {
        openCallCount++
        val override = nextOpenResult
        if (override != null) {
            nextOpenResult = null
            return override
        }
        val sessionId = "viewer-${host.id}-$openCallCount"
        val protocol = if (endpoint.viewerUri.lowercase().startsWith("spice://")) {
            ViewerProtocol.SPICE
        } else {
            ViewerProtocol.VNC
        }
        _sessions.update {
            it + (
                sessionId to ViewerSessionState(
                    sessionId = sessionId,
                    hostId = host.id,
                    hostName = host.name,
                    effectiveUri = endpoint.viewerUri,
                    protocol = protocol,
                    status = ViewerSessionStatus.CONNECTED,
                    inputMode = settings.defaultInputMode,
                    scaleMode = settings.defaultScalingMode
                )
            )
        }
        return TesshResult.Success(sessionId)
    }

    override suspend fun closeSession(sessionId: String) {
        closeCallCount++
        _sessions.update { it - sessionId }
    }

    override suspend fun closeAllSessions() {
        _sessions.value = emptyMap()
    }

    override suspend fun setActiveSession(sessionId: String?) = Unit

    override fun setInputMode(sessionId: String, mode: RemoteInputMode) {
        _sessions.update { map ->
            val current = map[sessionId] ?: return@update map
            map + (sessionId to current.copy(inputMode = mode))
        }
    }

    override fun setScaleMode(sessionId: String, mode: ViewerScaleMode) {
        _sessions.update { map ->
            val current = map[sessionId] ?: return@update map
            map + (sessionId to current.copy(scaleMode = mode))
        }
    }

    override fun moveCursorRelative(
        sessionId: String,
        dxNormalized: Float,
        dyNormalized: Float,
        sensitivity: Float
    ) = Unit

    override fun moveCursorAbsolute(sessionId: String, xNormalized: Float, yNormalized: Float) = Unit

    override suspend fun sendMouseAction(sessionId: String, action: RemoteMouseAction) {
        sentMouseActions += sessionId to action
    }

    override suspend fun sendMouseActionAt(
        sessionId: String,
        action: RemoteMouseAction,
        xNormalized: Float,
        yNormalized: Float
    ) {
        sentMouseActions += sessionId to action
    }

    override suspend fun sendKeyEvent(sessionId: String, keyCode: RemoteKeyCode, pressed: Boolean) {
        sentKeyEvents += Triple(sessionId, keyCode, pressed)
    }

    override suspend fun sendKeyTap(
        sessionId: String,
        keyCode: RemoteKeyCode,
        modifiers: Set<RemoteKeyCode>
    ) {
        sentKeyTaps += Triple(sessionId, keyCode, modifiers)
    }

    override suspend fun sendText(sessionId: String, text: String) {
        sentTexts += sessionId to text
    }

    override suspend fun sendKeyCombo(sessionId: String, combo: RemoteKeyCombo) {
        sentCombos += sessionId to combo
    }

    override suspend fun syncClipboardToRemote(sessionId: String, text: String) = Unit

    override fun observeRemoteClipboard(): Flow<Pair<String, String>> = remoteClipboard

    override fun markNetworkInterrupted() = Unit
}

class FakeHostMonitorManager : HostMonitorManager {
    private val _hostStatuses = MutableStateFlow<Map<String, HostStatus>>(emptyMap())
    override val hostStatuses: StateFlow<Map<String, HostStatus>> = _hostStatuses.asStateFlow()

    private val _hostTelemetry = MutableStateFlow<Map<String, HostTelemetry>>(emptyMap())
    override val hostTelemetry: StateFlow<Map<String, HostTelemetry>> = _hostTelemetry.asStateFlow()

    var probeResponses: ArrayDeque<HostStatus> = ArrayDeque()
    var defaultProbeStatus: HostStatus = HostStatus.STOPPED
    val pollingHostIds = mutableSetOf<String>()
    val fetchTelemetryCalls = mutableListOf<String>()

    override suspend fun refreshAllStatuses(hosts: List<HostConfig>, settings: AppSettings) {
        for (host in hosts) {
            val status = probeHostTcp(host, settings)
            setHostStatus(host.id, status)
        }
    }

    override suspend fun probeHostTcp(host: HostConfig, settings: AppSettings): HostStatus {
        val next = if (probeResponses.isNotEmpty()) probeResponses.removeFirst() else defaultProbeStatus
        return next
    }

    override suspend fun fetchTelemetry(
        host: HostConfig,
        credentials: AuthCredentials?,
        settings: AppSettings
    ): HostTelemetry {
        fetchTelemetryCalls += host.id
        return _hostTelemetry.value[host.id] ?: HostTelemetry()
    }

    override fun setHostStatus(hostId: String, status: HostStatus) {
        _hostStatuses.update { it + (hostId to status) }
    }

    fun setTelemetry(hostId: String, telemetry: HostTelemetry) {
        _hostTelemetry.update { it + (hostId to telemetry) }
    }

    override fun startViewerTelemetryPolling(
        hostId: String,
        host: HostConfig,
        credentials: AuthCredentials?,
        settings: AppSettings
    ) {
        pollingHostIds += hostId
    }

    override fun stopViewerTelemetryPolling(hostId: String) {
        pollingHostIds -= hostId
    }
}

class FakeWolEngine : WolEngine {
    val sentWolCalls = mutableListOf<Pair<String, Int>>()
    var nextResult: TesshResult<Unit> = TesshResult.Success(Unit)

    override fun validateMacAddress(mac: String): Boolean {
        val regex = Regex("^([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})$")
        return regex.matches(mac.trim())
    }

    override fun buildMagicPacket(mac: String): ByteArray = ByteArray(102)

    override suspend fun sendWakeOnLan(macAddress: String, port: Int): TesshResult<Unit> {
        sentWolCalls += macAddress to port
        return nextResult
    }
}

class FakeRemotePowerEngine : RemotePowerEngine {
    val powerOnCalls = mutableListOf<String>()
    var nextResult: TesshResult<Unit> = TesshResult.Success(Unit)

    override suspend fun powerOnHost(
        host: HostConfig,
        settings: AppSettings,
        parentCredentialsOverride: AuthCredentials?
    ): TesshResult<Unit> {
        powerOnCalls += host.id
        return nextResult
    }

    override suspend fun waitForHostOnline(
        host: HostConfig,
        settings: AppSettings
    ): TesshResult<Unit> = TesshResult.Success(Unit)
}

class FakeSessionServiceController : SessionServiceController {
    private val _isServiceRunning = MutableStateFlow(false)
    override val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    var lastSshCount = 0
    var lastViewerCount = 0

    override fun onActiveSessionsChanged(
        sshCount: Int,
        viewerCount: Int,
        keepInBackground: Boolean
    ) {
        lastSshCount = sshCount
        lastViewerCount = viewerCount
        _isServiceRunning.value = keepInBackground && (sshCount + viewerCount) > 0
    }

    override fun stopService() {
        _isServiceRunning.value = false
    }
}
