package com.exikun00.tessh.core.network.telemetry

import android.util.Log
import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.SecureVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HostMonitorManagerImpl @Inject constructor(
    private val sshSessionManager: SshSessionManager,
    private val secureVault: SecureVault,
    private val sshKeyRepository: SshKeyRepository
) : HostMonitorManager {

    private val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val probeSemaphore = Semaphore(MAX_CONCURRENT_PROBES)
    private val viewerPollingJobs = ConcurrentHashMap<String, Job>()
    private val lastCpuSamples = ConcurrentHashMap<String, LinuxTelemetryParser.CpuSample>()
    private val consecutiveFailures = ConcurrentHashMap<String, Int>()

    private val _hostStatuses = MutableStateFlow<Map<String, HostStatus>>(emptyMap())
    override val hostStatuses: StateFlow<Map<String, HostStatus>> = _hostStatuses.asStateFlow()

    private val _hostTelemetry = MutableStateFlow<Map<String, HostTelemetry>>(emptyMap())
    override val hostTelemetry: StateFlow<Map<String, HostTelemetry>> = _hostTelemetry.asStateFlow()

    override suspend fun refreshAllStatuses(hosts: List<HostConfig>, settings: AppSettings) {
        refreshAllStatuses(hosts = hosts, settings = settings, force = false)
    }

    override suspend fun refreshAllStatuses(
        hosts: List<HostConfig>,
        settings: AppSettings,
        force: Boolean
    ) {
        if ((!force && !settings.autoStatusPollingEnabled) || hosts.isEmpty()) return

        coroutineScope {
            hosts.map { host ->
                async(Dispatchers.IO) {
                    probeSemaphore.withPermit {
                        val status = probeHostTcp(host, settings)
                        setHostStatus(host.id, status)
                        if (status == HostStatus.ONLINE) {
                            if (host.authType == AuthType.PASSWORD || host.authType == AuthType.KEY) {
                                fetchTelemetry(host = host, credentials = null, settings = settings)
                            }
                        } else {
                            lastCpuSamples.remove(host.id)
                            consecutiveFailures.remove(host.id)
                            updateTelemetry(host.id, HostTelemetry())
                            sshSessionManager.closePooledConnection(host.id)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    override suspend fun probeHostTcp(host: HostConfig, settings: AppSettings): HostStatus =
        withContext(Dispatchers.IO) {
            val endpoint = EndpointResolver.resolveEndpoint(host)
            if (endpoint.ip.isBlank()) return@withContext HostStatus.STOPPED

            val timeoutSec = minOf(settings.connectionTimeoutSec.coerceAtLeast(1), MAX_PROBE_TIMEOUT_SEC)
            val timeoutMs = timeoutSec * 1000

            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(endpoint.ip, endpoint.sshPort), timeoutMs)
                    HostStatus.ONLINE
                }
            } catch (_: Throwable) {
                HostStatus.STOPPED
            }
        }

    override suspend fun fetchTelemetry(
        host: HostConfig,
        credentials: AuthCredentials?,
        settings: AppSettings
    ): HostTelemetry = withContext(Dispatchers.IO) {
        val loadedFromVault: AuthCredentials?
        val effectiveCredentials = if (credentials != null) {
            loadedFromVault = null
            credentials
        } else {
            loadedFromVault = loadStoredCredentials(host)
            loadedFromVault
        }

        if (effectiveCredentials == null) {
            return@withContext _hostTelemetry.value[host.id] ?: HostTelemetry()
        }

        try {
            val endpoint = EndpointResolver.resolveEndpoint(host)
            val previousCpu = lastCpuSamples[host.id]
            val command = if (previousCpu != null) {
                LinuxTelemetryParser.SINGLE_SAMPLE_COMMAND
            } else {
                LinuxTelemetryParser.TELEMETRY_COMMAND
            }

            val result = sshSessionManager.executePooledCommand(
                host = host,
                endpoint = endpoint,
                credentials = effectiveCredentials,
                command = command,
                settings = settings
            )

            when (result) {
                is TesshResult.Success -> {
                    val (parsed, latestSample) = LinuxTelemetryParser.parseSingleSampleOutput(
                        output = result.data,
                        previousCpuSample = previousCpu
                    )
                    if (latestSample != null) {
                        lastCpuSamples[host.id] = latestSample
                    }
                    if (parsed.hasMetrics) {
                        consecutiveFailures[host.id] = 0
                        val existing = _hostTelemetry.value[host.id]
                        val merged = HostTelemetry(
                            cpuPercent = parsed.cpuPercent ?: existing?.cpuPercent,
                            ramUsedGb = parsed.ramUsedGb ?: existing?.ramUsedGb,
                            ramTotalGb = parsed.ramTotalGb ?: existing?.ramTotalGb
                        )
                        updateTelemetry(host.id, merged)
                        merged
                    } else {
                        handleTelemetryFailure(host.id, "empty_or_unparseable_output")
                    }
                }

                is TesshResult.Failure -> {
                    handleTelemetryFailure(host.id, result.error::class.simpleName ?: "Unknown")
                }
            }
        } catch (t: Throwable) {
            handleTelemetryFailure(host.id, t::class.simpleName ?: "Exception")
        } finally {
            loadedFromVault?.clear()
        }
    }

    private fun handleTelemetryFailure(hostId: String, reason: String): HostTelemetry {
        val failures = consecutiveFailures.merge(hostId, 1, Int::plus) ?: 1
        runCatching {
            Log.w(LOG_TAG, "Telemetry fetch failed for host=$hostId (attempt=$failures, reason=$reason)")
        }
        return if (failures >= MAX_CONSECUTIVE_FAILURES) {
            lastCpuSamples.remove(hostId)
            val empty = HostTelemetry()
            updateTelemetry(hostId, empty)
            empty
        } else {
            _hostTelemetry.value[hostId] ?: HostTelemetry()
        }
    }

    override fun setHostStatus(hostId: String, status: HostStatus) {
        _hostStatuses.update { current -> current + (hostId to status) }
    }

    override fun startViewerTelemetryPolling(
        hostId: String,
        host: HostConfig,
        credentials: AuthCredentials?,
        settings: AppSettings
    ) {
        stopViewerTelemetryPolling(hostId)

        val intervalMs = settings.telemetryIntervalSec.coerceAtLeast(1) * 1000L
        val ownedCredentials = credentials?.let { copyCredentials(it) }
        val job = monitorScope.launch {
            try {
                while (isActive) {
                    fetchTelemetry(host, ownedCredentials, settings)
                    delay(intervalMs)
                }
            } finally {
                ownedCredentials?.clear()
            }
        }
        viewerPollingJobs[hostId] = job
    }

    override fun stopViewerTelemetryPolling(hostId: String) {
        viewerPollingJobs.remove(hostId)?.cancel()
        lastCpuSamples.remove(hostId)
        consecutiveFailures.remove(hostId)
    }

    private fun copyCredentials(credentials: AuthCredentials): AuthCredentials? = when (credentials) {
        is AuthCredentials.Password -> AuthCredentials.Password(credentials.password.copyOf())
        is AuthCredentials.SshKey -> AuthCredentials.SshKey(
            keyId = credentials.keyId,
            privateKeyBytes = credentials.privateKeyBytes.copyOf(),
            passphrase = credentials.passphrase?.copyOf()
        )
        AuthCredentials.None -> null
    }

    private fun updateTelemetry(hostId: String, telemetry: HostTelemetry) {
        _hostTelemetry.update { current -> current + (hostId to telemetry) }
    }

    private suspend fun loadStoredCredentials(host: HostConfig): AuthCredentials? = when (host.authType) {
        AuthType.PASSWORD -> {
            val password = secureVault.getHostPassword(host.id) ?: return null
            AuthCredentials.Password(password)
        }

        AuthType.KEY -> {
            val keyId = host.authKeyId ?: return null
            val alias = sshKeyRepository.getPrivateKeyAlias(keyId) ?: return null
            val privateKeyBytes = secureVault.getPrivateKey(alias) ?: return null
            AuthCredentials.SshKey(keyId = keyId, privateKeyBytes = privateKeyBytes)
        }

        AuthType.PROMPT -> null
    }

    companion object {
        private const val LOG_TAG = "TesshTelemetry"
        private const val MAX_CONCURRENT_PROBES = 4
        private const val MAX_PROBE_TIMEOUT_SEC = 3
        private const val MAX_CONSECUTIVE_FAILURES = 3
    }
}
