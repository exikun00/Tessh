package com.exikun00.tessh.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exikun00.tessh.domain.engine.SessionServiceController
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.ViewerSessionManager
import com.exikun00.tessh.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MainUiState(
    val selectedTab: TesshTab = TesshTab.HOSTS,
    val isSettingsOpen: Boolean = false,
    val activeSshSessionCount: Int = 0,
    val activeViewerSessionCount: Int = 0,
    val authPrompt: AuthPromptState? = null,
    val hostKeyWarning: HostKeyWarningState? = null,
    val keepScreenOn: Boolean = true,
    val isConnecting: Boolean = false
)

sealed interface MainUiEvent {
    data class ShowToast(val message: String) : MainUiEvent
}

@HiltViewModel
class MainViewModel @Inject constructor(
    private val coordinator: AppSessionCoordinator,
    private val sshSessionManager: SshSessionManager,
    private val viewerSessionManager: ViewerSessionManager,
    private val settingsRepository: SettingsRepository,
    private val sessionServiceController: SessionServiceController
) : ViewModel() {

    private val _events = MutableSharedFlow<MainUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<MainUiEvent> = _events.asSharedFlow()

    val uiState: StateFlow<MainUiState> = combine(
        combine(
            coordinator.selectedTab,
            coordinator.isSettingsOpen,
            coordinator.authPrompt,
            coordinator.hostKeyWarning,
            coordinator.connectingHostIds
        ) { tab, settingsOpen, authPrompt, hostKeyWarning, connectingIds ->
            NavigationAndModalSlice(
                selectedTab = tab,
                isSettingsOpen = settingsOpen,
                authPrompt = authPrompt,
                hostKeyWarning = hostKeyWarning,
                isConnecting = connectingIds.isNotEmpty()
            )
        },
        sshSessionManager.sessions,
        viewerSessionManager.sessions,
        settingsRepository.observeSettings()
    ) { navSlice, sshSessions, viewerSessions, settings ->
        MainUiState(
            selectedTab = navSlice.selectedTab,
            isSettingsOpen = navSlice.isSettingsOpen,
            activeSshSessionCount = sshSessions.size,
            activeViewerSessionCount = viewerSessions.size,
            authPrompt = navSlice.authPrompt,
            hostKeyWarning = navSlice.hostKeyWarning,
            keepScreenOn = settings.keepScreenOnDuringSession &&
                (sshSessions.isNotEmpty() || viewerSessions.isNotEmpty()),
            isConnecting = navSlice.isConnecting
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState()
    )

    init {
        viewModelScope.launch {
            coordinator.toastMessages.collect { message ->
                _events.emit(MainUiEvent.ShowToast(message))
            }
        }
        viewModelScope.launch {
            combine(
                sshSessionManager.sessions,
                viewerSessionManager.sessions,
                settingsRepository.observeSettings()
            ) { sshSessions, viewerSessions, settings ->
                Triple(sshSessions.size, viewerSessions.size, settings.keepSessionsInBackground)
            }.collect { (sshCount, viewerCount, keepInBackground) ->
                sessionServiceController.onActiveSessionsChanged(
                    sshCount = sshCount,
                    viewerCount = viewerCount,
                    keepInBackground = keepInBackground
                )
            }
        }
    }

    fun selectTab(tab: TesshTab) {
        coordinator.selectTab(tab)
    }

    fun openSettings() {
        coordinator.openSettings()
    }

    fun closeSettings() {
        coordinator.closeSettings()
    }

    fun submitAuthPrompt(password: CharArray, savePassword: Boolean) {
        viewModelScope.launch {
            coordinator.submitAuthPrompt(password, savePassword)
        }
    }

    fun dismissAuthPrompt() {
        coordinator.dismissAuthPrompt()
    }

    fun acceptHostKeyWarning() {
        viewModelScope.launch {
            coordinator.acceptHostKeyWarning()
        }
    }

    fun dismissHostKeyWarning() {
        coordinator.dismissHostKeyWarning()
    }

    fun showToast(message: String) {
        coordinator.showToast(message)
    }

    private data class NavigationAndModalSlice(
        val selectedTab: TesshTab,
        val isSettingsOpen: Boolean,
        val authPrompt: AuthPromptState?,
        val hostKeyWarning: HostKeyWarningState?,
        val isConnecting: Boolean
    )
}
