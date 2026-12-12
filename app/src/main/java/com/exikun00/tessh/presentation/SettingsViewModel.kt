package com.exikun00.tessh.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.repository.KnownHostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val knownHosts: List<KnownHost> = emptyList(),
    val isKnownHostsDialogOpen: Boolean = false,
    val isClearKnownHostsConfirmOpen: Boolean = false,
    val isResetDefaultsConfirmOpen: Boolean = false
)

sealed interface SettingsUiEvent {
    data class ShowToast(val message: String) : SettingsUiEvent
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val knownHostRepository: KnownHostRepository,
    private val coordinator: AppSessionCoordinator
) : ViewModel() {

    private val isKnownHostsDialogOpen = MutableStateFlow(false)
    private val isClearKnownHostsConfirmOpen = MutableStateFlow(false)
    private val isResetDefaultsConfirmOpen = MutableStateFlow(false)

    private val _events = MutableSharedFlow<SettingsUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<SettingsUiEvent> = _events.asSharedFlow()

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.observeSettings(),
        knownHostRepository.observeKnownHosts(),
        isKnownHostsDialogOpen,
        isClearKnownHostsConfirmOpen,
        isResetDefaultsConfirmOpen
    ) { settings, knownHosts, knownHostsOpen, clearConfirmOpen, resetConfirmOpen ->
        SettingsUiState(
            settings = settings,
            knownHosts = knownHosts,
            isKnownHostsDialogOpen = knownHostsOpen,
            isClearKnownHostsConfirmOpen = clearConfirmOpen,
            isResetDefaultsConfirmOpen = resetConfirmOpen
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    // 1. Red y Conexiones
    fun setConnectionTimeoutSec(seconds: Int) = updateSetting {
        it.copy(connectionTimeoutSec = seconds.coerceIn(5, 60))
    }

    fun setSshKeepAliveIntervalSec(seconds: Int) = updateSetting {
        it.copy(sshKeepAliveIntervalSec = seconds.coerceIn(0, 300))
    }

    fun setStrictHostKeyVerification(enabled: Boolean) = updateSetting {
        it.copy(strictHostKeyVerification = enabled)
    }

    fun setAutoSshTunnelForViewer(enabled: Boolean) = updateSetting {
        it.copy(autoSshTunnelForViewer = enabled)
    }

    fun setWolPort(port: Int) = updateSetting {
        it.copy(wolPort = port.coerceIn(1, 65535))
    }

    // 2. Telemetría y Encendido
    fun setAutoStatusPollingEnabled(enabled: Boolean) = updateSetting {
        it.copy(autoStatusPollingEnabled = enabled)
    }

    fun setTelemetryIntervalSec(seconds: Int) = updateSetting {
        it.copy(telemetryIntervalSec = seconds.coerceIn(1, 120))
    }

    fun setPowerOnWaitTimeoutSec(seconds: Int) = updateSetting {
        it.copy(powerOnWaitTimeoutSec = seconds.coerceIn(15, 300))
    }

    // 3. Terminal SSH
    fun setTerminalFontSizeSp(sizeSp: Int) = updateSetting {
        it.copy(
            terminalFontSizeSp = sizeSp.coerceIn(
                AppSettings.MIN_TERMINAL_FONT_SIZE_SP,
                AppSettings.MAX_TERMINAL_FONT_SIZE_SP
            )
        )
    }

    fun setTerminalScrollbackLines(lines: Int) = updateSetting {
        it.copy(terminalScrollbackLines = lines.coerceIn(200, 10000))
    }

    fun setKeepScreenOnDuringSession(enabled: Boolean) = updateSetting {
        it.copy(keepScreenOnDuringSession = enabled)
    }

    fun setExtraKeysHapticFeedback(enabled: Boolean) = updateSetting {
        it.copy(extraKeysHapticFeedback = enabled)
    }

    // 4. Remote Viewer
    fun setDefaultInputMode(mode: RemoteInputMode) = updateSetting {
        it.copy(defaultInputMode = mode)
    }

    fun setTrackpadSensitivity(sensitivity: Float) = updateSetting {
        it.copy(trackpadSensitivity = sensitivity.coerceIn(0.5f, 2.5f))
    }

    fun setDefaultScalingMode(mode: ViewerScaleMode) = updateSetting {
        it.copy(defaultScalingMode = mode)
    }

    fun setAutoSyncClipboard(enabled: Boolean) = updateSetting {
        it.copy(autoSyncClipboard = enabled)
    }

    // 5. Seguridad y Servicio
    fun setKeepSessionsInBackground(enabled: Boolean) = updateSetting {
        it.copy(keepSessionsInBackground = enabled)
    }

    fun setRequireBiometricForCredentials(enabled: Boolean) = updateSetting {
        it.copy(requireBiometricForCredentials = enabled)
    }

    fun notifyMessage(message: String) {
        if (message.isBlank()) return
        coordinator.showToast(message)
        viewModelScope.launch {
            _events.emit(SettingsUiEvent.ShowToast(message))
        }
    }

    // Known Hosts & Reset
    fun openKnownHostsDialog() {
        isKnownHostsDialogOpen.value = true
    }

    fun dismissKnownHostsDialog() {
        isKnownHostsDialogOpen.value = false
    }

    fun deleteKnownHost(hostAndPort: String) {
        viewModelScope.launch {
            knownHostRepository.deleteKnownHost(hostAndPort)
            val msg = "Huella eliminada: $hostAndPort"
            coordinator.showToast(msg)
            _events.emit(SettingsUiEvent.ShowToast(msg))
        }
    }

    fun requestClearKnownHosts() {
        isClearKnownHostsConfirmOpen.value = true
    }

    fun dismissClearKnownHosts() {
        isClearKnownHostsConfirmOpen.value = false
    }

    fun confirmClearKnownHosts() {
        isClearKnownHostsConfirmOpen.value = false
        viewModelScope.launch {
            knownHostRepository.clearAll()
            val msg = "Lista de hosts conocidos limpiada"
            coordinator.showToast(msg)
            _events.emit(SettingsUiEvent.ShowToast(msg))
        }
    }

    fun requestResetDefaults() {
        isResetDefaultsConfirmOpen.value = true
    }

    fun dismissResetDefaults() {
        isResetDefaultsConfirmOpen.value = false
    }

    fun confirmResetDefaults() {
        isResetDefaultsConfirmOpen.value = false
        viewModelScope.launch {
            settingsRepository.resetToDefaults()
            val msg = "Configuración restaurada a valores por defecto"
            coordinator.showToast(msg)
            _events.emit(SettingsUiEvent.ShowToast(msg))
        }
    }

    private fun updateSetting(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(transform)
        }
    }
}
