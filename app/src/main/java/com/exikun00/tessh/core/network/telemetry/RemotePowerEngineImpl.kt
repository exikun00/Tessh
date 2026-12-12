package com.exikun00.tessh.core.network.telemetry

import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.RemotePowerEngine
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.WolEngine
import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.SecureVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RemotePowerEngineImpl @Inject constructor(
    private val hostRepository: HostRepository,
    private val sshSessionManager: SshSessionManager,
    private val wolEngine: WolEngine,
    private val hostMonitorManager: HostMonitorManager,
    private val secureVault: SecureVault,
    private val sshKeyRepository: SshKeyRepository
) : RemotePowerEngine {

    override suspend fun powerOnHost(
        host: HostConfig,
        settings: AppSettings,
        parentCredentialsOverride: AuthCredentials?
    ): TesshResult<Unit> = withContext(Dispatchers.IO) {
        if (host.hostType.isPhysical) {
            return@withContext wolEngine.sendWakeOnLan(
                macAddress = host.parentHostOrMac,
                port = settings.wolPort
            )
        }

        val parentQuery = host.parentHostOrMac.trim()
        if (parentQuery.isEmpty()) {
            return@withContext TesshResult.Failure(TesshError.ParentHypervisorNotFound)
        }

        val parentHost = hostRepository.findHostByNameOrIp(parentQuery)
            ?: return@withContext TesshResult.Failure(TesshError.ParentHypervisorNotFound)

        val loadedCredentials: AuthCredentials?
        val parentCredentials = if (parentCredentialsOverride != null) {
            loadedCredentials = null
            parentCredentialsOverride
        } else {
            val resolved = loadStoredCredentials(parentHost)
            when (resolved) {
                is TesshResult.Success -> {
                    loadedCredentials = resolved.data
                    resolved.data
                }
                is TesshResult.Failure -> return@withContext resolved
            }
        }

        try {
            val parentEndpoint = EndpointResolver.resolveEndpoint(parentHost)
            when (host.hostType) {
                HostType.QEMU_KVM,
                HostType.QEMU_SPICE -> {
                    val cmd = HypervisorCommandBuilder.buildVirshStartCommand(host.name)
                    executeAndMapUnit(parentHost, parentEndpoint, parentCredentials, cmd, settings)
                }

                HostType.PROXMOX_VE -> {
                    powerOnProxmoxVm(host, parentHost, parentEndpoint, parentCredentials, settings)
                }

                HostType.LXC_CONTAINER -> {
                    powerOnLxcContainer(host, parentHost, parentEndpoint, parentCredentials, settings)
                }

                HostType.PHYSICAL_SERVER,
                HostType.WORKSTATION -> TesshResult.Failure(TesshError.Unknown("Tipo de host no virtual"))
            }
        } finally {
            loadedCredentials?.clear()
        }
    }

    override suspend fun waitForHostOnline(
        host: HostConfig,
        settings: AppSettings
    ): TesshResult<Unit> = withContext(Dispatchers.IO) {
        hostMonitorManager.setHostStatus(host.id, HostStatus.BOOTING)

        val timeoutMs = settings.powerOnWaitTimeoutSec.coerceAtLeast(3) * 1000L
        val deadline = System.currentTimeMillis() + timeoutMs

        while (System.currentTimeMillis() <= deadline) {
            val status = hostMonitorManager.probeHostTcp(host, settings)
            if (status == HostStatus.ONLINE) {
                hostMonitorManager.setHostStatus(host.id, HostStatus.ONLINE)
                runCatching { hostMonitorManager.fetchTelemetry(host, null, settings) }
                return@withContext TesshResult.Success(Unit)
            }
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            delay(minOf(POLL_INTERVAL_MS, remaining))
        }

        hostMonitorManager.setHostStatus(host.id, HostStatus.STOPPED)
        TesshResult.Failure(TesshError.ConnectionTimeout)
    }

    private suspend fun powerOnProxmoxVm(
        guest: HostConfig,
        parentHost: HostConfig,
        parentEndpoint: com.exikun00.tessh.domain.model.ResolvedEndpoint,
        parentCredentials: AuthCredentials,
        settings: AppSettings
    ): TesshResult<Unit> {
        val directId = guest.name.trim().takeIf { HypervisorCommandBuilder.isNumericId(it) }
        val vmid = if (directId != null) {
            directId
        } else {
            val listResult = sshSessionManager.executeCommand(
                host = parentHost,
                endpoint = parentEndpoint,
                credentials = parentCredentials,
                command = HypervisorCommandBuilder.PROXMOX_QM_LIST_COMMAND,
                settings = settings
            )
            when (listResult) {
                is TesshResult.Failure -> return listResult
                is TesshResult.Success -> {
                    HypervisorCommandBuilder.parseProxmoxVmid(listResult.data, guest.name)
                        ?: return TesshResult.Failure(
                            TesshError.HypervisorCommandFailed(
                                "No se encontró el VMID de '${guest.name}' en Proxmox (qm list)"
                            )
                        )
                }
            }
        }

        val startCmd = HypervisorCommandBuilder.buildProxmoxStartCommand(vmid)
        return executeAndMapUnit(parentHost, parentEndpoint, parentCredentials, startCmd, settings)
    }

    private suspend fun powerOnLxcContainer(
        guest: HostConfig,
        parentHost: HostConfig,
        parentEndpoint: com.exikun00.tessh.domain.model.ResolvedEndpoint,
        parentCredentials: AuthCredentials,
        settings: AppSettings
    ): TesshResult<Unit> {
        val directId = guest.name.trim().takeIf { HypervisorCommandBuilder.isNumericId(it) }
        val resolvedCtid: String? = if (directId != null) {
            directId
        } else {
            val pctListResult = sshSessionManager.executeCommand(
                host = parentHost,
                endpoint = parentEndpoint,
                credentials = parentCredentials,
                command = HypervisorCommandBuilder.PROXMOX_PCT_LIST_COMMAND,
                settings = settings
            )
            when (pctListResult) {
                is TesshResult.Success ->
                    HypervisorCommandBuilder.parseProxmoxCtid(pctListResult.data, guest.name)
                is TesshResult.Failure -> null
            }
        }

        if (resolvedCtid != null) {
            val pctResult = executeAndMapUnit(
                parentHost,
                parentEndpoint,
                parentCredentials,
                HypervisorCommandBuilder.buildPctStartCommand(resolvedCtid),
                settings
            )
            if (pctResult.isSuccess) return pctResult
        }

        // Fallback to standard lxc-start
        val fallbackCmd = HypervisorCommandBuilder.buildLxcStartFallbackCommand(guest.name)
        return executeAndMapUnit(parentHost, parentEndpoint, parentCredentials, fallbackCmd, settings)
    }

    private suspend fun executeAndMapUnit(
        parentHost: HostConfig,
        parentEndpoint: com.exikun00.tessh.domain.model.ResolvedEndpoint,
        parentCredentials: AuthCredentials,
        command: String,
        settings: AppSettings
    ): TesshResult<Unit> {
        return when (
            val result = sshSessionManager.executeCommand(
                host = parentHost,
                endpoint = parentEndpoint,
                credentials = parentCredentials,
                command = command,
                settings = settings
            )
        ) {
            is TesshResult.Success -> TesshResult.Success(Unit)
            is TesshResult.Failure -> result
        }
    }

    private suspend fun loadStoredCredentials(host: HostConfig): TesshResult<AuthCredentials> =
        when (host.authType) {
            AuthType.PASSWORD -> {
                val password = secureVault.getHostPassword(host.id)
                    ?: return TesshResult.Failure(TesshError.AuthenticationFailed)
                TesshResult.Success(AuthCredentials.Password(password))
            }

            AuthType.KEY -> {
                val keyId = host.authKeyId
                    ?: return TesshResult.Failure(TesshError.MissingSshKey)
                val alias = sshKeyRepository.getPrivateKeyAlias(keyId)
                    ?: return TesshResult.Failure(TesshError.MissingSshKey)
                val privateKeyBytes = secureVault.getPrivateKey(alias)
                    ?: return TesshResult.Failure(TesshError.MissingSshKey)
                TesshResult.Success(AuthCredentials.SshKey(keyId = keyId, privateKeyBytes = privateKeyBytes))
            }

            AuthType.PROMPT -> TesshResult.Failure(TesshError.AuthenticationFailed)
        }

    companion object {
        private const val POLL_INTERVAL_MS = 3_000L
    }
}
