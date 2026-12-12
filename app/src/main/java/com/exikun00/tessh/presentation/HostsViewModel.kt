package com.exikun00.tessh.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.ConnectionProtocol
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.HostWithRuntimeState
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.toUserMessage
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.usecase.DeleteHostUseCase
import com.exikun00.tessh.domain.usecase.PowerControlUseCase
import com.exikun00.tessh.domain.usecase.SaveHostUseCase
import com.exikun00.tessh.domain.usecase.SwitchHostRouteUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class HostFilter {
    ALL,
    ONLINE,
    REMOTE_VIEWER,
    STOPPED
}

data class HostsUiState(
    val allHosts: List<HostWithRuntimeState> = emptyList(),
    val filteredHosts: List<HostWithRuntimeState> = emptyList(),
    val searchQuery: String = "",
    val selectedFilter: HostFilter = HostFilter.ALL,
    val availableSshKeys: List<SshKeyRecord> = emptyList(),
    val poweringHostIds: Set<String> = emptySet(),
    val connectingHostIds: Set<String> = emptySet(),
    val isRefreshing: Boolean = false,
    val editingHost: HostConfig? = null,
    val isHostModalOpen: Boolean = false
)

sealed interface HostsUiEvent {
    data class ShowToast(val message: String) : HostsUiEvent
    data class PowerOnFailed(val hostId: String, val error: TesshError) : HostsUiEvent
}

@HiltViewModel
class HostsViewModel @Inject constructor(
    private val hostRepository: HostRepository,
    private val sshKeyRepository: SshKeyRepository,
    private val settingsRepository: SettingsRepository,
    private val hostMonitorManager: HostMonitorManager,
    private val switchHostRouteUseCase: SwitchHostRouteUseCase,
    private val powerControlUseCase: PowerControlUseCase,
    private val saveHostUseCase: SaveHostUseCase,
    private val deleteHostUseCase: DeleteHostUseCase,
    private val coordinator: AppSessionCoordinator
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedFilter = MutableStateFlow(HostFilter.ALL)
    private val poweringHostIds = MutableStateFlow<Set<String>>(emptySet())
    private val isRefreshing = MutableStateFlow(false)
    private val modalState = MutableStateFlow(HostModalSlice())

    private val _events = MutableSharedFlow<HostsUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HostsUiEvent> = _events.asSharedFlow()

    val uiState: StateFlow<HostsUiState> = combine(
        combine(
            hostRepository.observeHosts(),
            hostMonitorManager.hostStatuses,
            hostMonitorManager.hostTelemetry,
            sshKeyRepository.observeKeys()
        ) { hosts, statuses, telemetryMap, keys ->
            val runtimeHosts = hosts.map { config ->
                HostWithRuntimeState(
                    config = config,
                    status = statuses[config.id] ?: HostStatus.UNKNOWN,
                    telemetry = telemetryMap[config.id] ?: HostTelemetry(),
                    resolvedEndpoint = EndpointResolver.resolveEndpoint(config)
                )
            }
            runtimeHosts to keys
        },
        combine(
            searchQuery,
            selectedFilter,
            poweringHostIds,
            coordinator.connectingHostIds,
            isRefreshing
        ) { query, filter, powering, connecting, refreshing ->
            FilterAndLoadSlice(query, filter, powering, connecting, refreshing)
        },
        modalState
    ) { (runtimeHosts, keys), slice, modal ->
        val filtered = filterHosts(runtimeHosts, slice.query, slice.filter)
        HostsUiState(
            allHosts = runtimeHosts,
            filteredHosts = filtered,
            searchQuery = slice.query,
            selectedFilter = slice.filter,
            availableSshKeys = keys,
            poweringHostIds = slice.powering,
            connectingHostIds = slice.connecting,
            isRefreshing = slice.refreshing,
            editingHost = modal.editingHost,
            isHostModalOpen = modal.isOpen
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HostsUiState()
    )

    init {
        viewModelScope.launch {
            val settings = settingsRepository.getSettings()
            if (settings.autoStatusPollingEnabled) {
                val hosts = hostRepository.observeHosts().first()
                if (hosts.isNotEmpty()) {
                    hostMonitorManager.refreshAllStatuses(hosts, settings, force = false)
                }
            }
        }
    }

    suspend fun runPeriodicPolling() {
        settingsRepository.observeSettings()
            .map { it.autoStatusPollingEnabled to it.telemetryIntervalSec }
            .distinctUntilChanged()
            .collectLatest { (enabled, telemetryIntervalSec) ->
                if (!enabled) return@collectLatest
                val intervalMs = maxOf(telemetryIntervalSec, MIN_HOST_LIST_POLL_SEC) * 1000L
                while (currentCoroutineContext().isActive) {
                    val hosts = hostRepository.observeHosts().first()
                    if (hosts.isNotEmpty()) {
                        val latestSettings = settingsRepository.getSettings()
                        hostMonitorManager.refreshAllStatuses(hosts, latestSettings, force = false)
                    }
                    delay(intervalMs)
                }
            }
    }

    fun onSearchQueryChange(query: String) {
        searchQuery.value = query
    }

    fun onFilterSelected(filter: HostFilter) {
        selectedFilter.value = filter
    }

    fun refreshStatuses() {
        viewModelScope.launch {
            isRefreshing.value = true
            try {
                val hosts = hostRepository.observeHosts().first()
                val settings = settingsRepository.getSettings()
                hostMonitorManager.refreshAllStatuses(hosts, settings, force = true)
            } finally {
                isRefreshing.value = false
            }
        }
    }

    fun selectRoute(hostId: String, activeAddressIndex: Int) {
        viewModelScope.launch {
            when (val result = switchHostRouteUseCase(hostId, activeAddressIndex)) {
                is TesshResult.Success -> {
                    val endpoint = result.data
                    val msg = "Ruta activa: ${endpoint.routeLabel} (${endpoint.ip})"
                    coordinator.showToast(msg)
                    _events.emit(HostsUiEvent.ShowToast(msg))
                    val updatedHost = hostRepository.getHostById(hostId)
                    if (updatedHost != null) {
                        val settings = settingsRepository.getSettings()
                        hostMonitorManager.refreshAllStatuses(listOf(updatedHost), settings, force = true)
                    }
                }

                is TesshResult.Failure -> {
                    val msg = result.error.toUserMessage()
                    coordinator.showToast(msg)
                    _events.emit(HostsUiEvent.ShowToast(msg))
                }
            }
        }
    }

    fun openAddHostModal() {
        modalState.value = HostModalSlice(isOpen = true, editingHost = null)
    }

    fun openEditHostModal(host: HostConfig) {
        modalState.value = HostModalSlice(isOpen = true, editingHost = host)
    }

    fun dismissHostModal() {
        modalState.value = HostModalSlice(isOpen = false, editingHost = null)
    }

    fun saveHost(host: HostConfig, password: CharArray? = null) {
        viewModelScope.launch {
            when (val result = saveHostUseCase(host, password)) {
                is TesshResult.Success -> {
                    val isUpdate = host.id.isNotBlank()
                    val msg = if (isUpdate) {
                        "Equipo actualizado: ${result.data.name}"
                    } else {
                        "Equipo guardado: ${result.data.name}"
                    }
                    dismissHostModal()
                    coordinator.showToast(msg)
                    _events.emit(HostsUiEvent.ShowToast(msg))
                    val settings = settingsRepository.getSettings()
                    if (settings.autoStatusPollingEnabled) {
                        hostMonitorManager.refreshAllStatuses(listOf(result.data), settings, force = true)
                    }
                }

                is TesshResult.Failure -> {
                    val msg = result.error.toUserMessage()
                    coordinator.showToast(msg)
                    _events.emit(HostsUiEvent.ShowToast(msg))
                }
            }
        }
    }

    fun deleteHost(hostId: String) {
        viewModelScope.launch {
            deleteHostUseCase(hostId)
            dismissHostModal()
            val msg = "Equipo eliminado"
            coordinator.showToast(msg)
            _events.emit(HostsUiEvent.ShowToast(msg))
        }
    }

    fun powerOnHost(hostId: String) {
        if (hostId in poweringHostIds.value) return
        viewModelScope.launch {
            poweringHostIds.update { it + hostId }
            try {
                when (val result = powerControlUseCase(hostId)) {
                    is TesshResult.Success -> {
                        val msg = "Equipo encendido y en línea"
                        coordinator.showToast(msg)
                        _events.emit(HostsUiEvent.ShowToast(msg))
                    }

                    is TesshResult.Failure -> {
                        val msg = result.error.toUserMessage()
                        coordinator.showToast(msg)
                        _events.emit(HostsUiEvent.PowerOnFailed(hostId, result.error))
                        _events.emit(HostsUiEvent.ShowToast(msg))
                    }
                }
            } finally {
                poweringHostIds.update { it - hostId }
            }
        }
    }

    fun connectSsh(hostId: String) {
        viewModelScope.launch {
            coordinator.connect(hostId = hostId, protocol = ConnectionProtocol.SSH)
        }
    }

    fun connectViewer(hostId: String) {
        viewModelScope.launch {
            coordinator.connect(hostId = hostId, protocol = ConnectionProtocol.VIEWER)
        }
    }

    private fun filterHosts(
        hosts: List<HostWithRuntimeState>,
        query: String,
        filter: HostFilter
    ): List<HostWithRuntimeState> {
        val trimmed = query.trim().lowercase()
        return hosts.filter { item ->
            val matchesFilter = when (filter) {
                HostFilter.ALL -> true
                HostFilter.ONLINE -> item.status == HostStatus.ONLINE
                HostFilter.REMOTE_VIEWER -> item.resolvedEndpoint.hasViewerUri
                HostFilter.STOPPED -> item.status == HostStatus.STOPPED || item.status == HostStatus.UNKNOWN
            }
            if (!matchesFilter) return@filter false
            if (trimmed.isEmpty()) return@filter true

            item.config.name.lowercase().contains(trimmed) ||
                item.config.primaryIp.lowercase().contains(trimmed) ||
                item.resolvedEndpoint.ip.lowercase().contains(trimmed) ||
                item.config.hostType.label.lowercase().contains(trimmed) ||
                item.config.osLabel.lowercase().contains(trimmed) ||
                item.config.alternativeAddresses.any { alt ->
                    alt.label.lowercase().contains(trimmed) || alt.ip.lowercase().contains(trimmed)
                }
        }
    }

    private data class HostModalSlice(
        val isOpen: Boolean = false,
        val editingHost: HostConfig? = null
    )

    private data class FilterAndLoadSlice(
        val query: String,
        val filter: HostFilter,
        val powering: Set<String>,
        val connecting: Set<String>,
        val refreshing: Boolean
    )

    companion object {
        private const val MIN_HOST_LIST_POLL_SEC = 10
    }
}
