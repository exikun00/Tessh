package com.exikun00.tessh.domain.engine

import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import kotlinx.coroutines.flow.StateFlow

interface HostMonitorManager {
    val hostStatuses: StateFlow<Map<String, HostStatus>>
    val hostTelemetry: StateFlow<Map<String, HostTelemetry>>

    suspend fun refreshAllStatuses(hosts: List<HostConfig>, settings: AppSettings)

    suspend fun refreshAllStatuses(
        hosts: List<HostConfig>,
        settings: AppSettings,
        force: Boolean
    ) {
        refreshAllStatuses(hosts, settings)
    }

    suspend fun probeHostTcp(host: HostConfig, settings: AppSettings): HostStatus

    suspend fun fetchTelemetry(
        host: HostConfig,
        credentials: AuthCredentials?,
        settings: AppSettings
    ): HostTelemetry

    fun setHostStatus(hostId: String, status: HostStatus)

    fun startViewerTelemetryPolling(
        hostId: String,
        host: HostConfig,
        credentials: AuthCredentials?,
        settings: AppSettings
    )

    fun stopViewerTelemetryPolling(hostId: String)
}
