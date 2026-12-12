package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.RemotePowerEngine
import com.exikun00.tessh.domain.engine.WolEngine
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import kotlinx.coroutines.delay
import javax.inject.Inject

class PowerControlUseCase @Inject constructor(
    private val hostRepository: HostRepository,
    private val settingsRepository: SettingsRepository,
    private val wolEngine: WolEngine,
    private val remotePowerEngine: RemotePowerEngine,
    private val hostMonitorManager: HostMonitorManager
) {
    internal var pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS

    suspend operator fun invoke(
        hostId: String,
        parentCredentialsOverride: AuthCredentials? = null
    ): TesshResult<Unit> {
        val host = hostRepository.getHostById(hostId)
            ?: return TesshResult.Failure(TesshError.Unknown("Equipo no encontrado"))

        val settings = settingsRepository.getSettings()
        hostMonitorManager.setHostStatus(host.id, HostStatus.BOOTING)

        val triggerResult: TesshResult<Unit> = if (host.hostType.isPhysical) {
            val mac = host.parentHostOrMac.trim()
            if (!wolEngine.validateMacAddress(mac)) {
                hostMonitorManager.setHostStatus(host.id, HostStatus.STOPPED)
                return TesshResult.Failure(TesshError.InvalidMacAddress)
            }
            wolEngine.sendWakeOnLan(macAddress = mac, port = settings.wolPort)
        } else {
            if (host.parentHostOrMac.isBlank()) {
                hostMonitorManager.setHostStatus(host.id, HostStatus.STOPPED)
                return TesshResult.Failure(TesshError.ParentHypervisorNotFound)
            }
            remotePowerEngine.powerOnHost(
                host = host,
                settings = settings,
                parentCredentialsOverride = parentCredentialsOverride
            )
        }

        if (triggerResult is TesshResult.Failure) {
            hostMonitorManager.setHostStatus(host.id, HostStatus.STOPPED)
            return triggerResult
        }

        val maxWaitMs = settings.powerOnWaitTimeoutSec.coerceAtLeast(3) * 1000L
        var elapsedMs = 0L
        while (elapsedMs < maxWaitMs) {
            val status = hostMonitorManager.probeHostTcp(host, settings)
            if (status == HostStatus.ONLINE) {
                hostMonitorManager.setHostStatus(host.id, HostStatus.ONLINE)
                runCatching { hostMonitorManager.fetchTelemetry(host, null, settings) }
                return TesshResult.Success(Unit)
            }
            val stepMs = minOf(pollIntervalMs, maxWaitMs - elapsedMs)
            delay(stepMs)
            elapsedMs += stepMs
        }

        val finalStatus = hostMonitorManager.probeHostTcp(host, settings)
        if (finalStatus == HostStatus.ONLINE) {
            hostMonitorManager.setHostStatus(host.id, HostStatus.ONLINE)
            runCatching { hostMonitorManager.fetchTelemetry(host, null, settings) }
            return TesshResult.Success(Unit)
        }

        hostMonitorManager.setHostStatus(host.id, HostStatus.STOPPED)
        return TesshResult.Failure(TesshError.ConnectionTimeout)
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MS = 3_000L
    }
}
