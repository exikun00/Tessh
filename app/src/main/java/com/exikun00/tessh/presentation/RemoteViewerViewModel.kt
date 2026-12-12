package com.exikun00.tessh.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.ViewerSessionManager
import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.ConnectionProtocol
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteKeyCombo
import com.exikun00.tessh.domain.model.RemoteMouseAction
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.model.ViewerSessionState
import com.exikun00.tessh.domain.model.ViewerSessionStatus
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ViewerHostAvailability {
    ACTIVE,
    OPEN,
    AVAILABLE
}

data class ViewerCompatibleHost(
    val host: HostConfig,
    val resolvedEndpoint: ResolvedEndpoint,
    val availability: ViewerHostAvailability,
    val existingSessionId: String? = null
)

data class RemoteViewerUiState(
    val sessions: List<ViewerSessionState> = emptyList(),
    val activeSessionId: String? = null,
    val activeSession: ViewerSessionState? = null,
    val activeFrameBuffer: ViewerFrameBuffer? = null,
    val compatibleOnlineHosts: List<ViewerCompatibleHost> = emptyList(),
    val isInstancePickerOpen: Boolean = false,
    val isKeyboardVisible: Boolean = false,
    val activeRibbonModifiers: Set<RemoteKeyCode> = emptySet(),
    val isFullscreen: Boolean = false,
    val isFullscreenControlsVisible: Boolean = true,
    val isExtraMenuOpen: Boolean = false,
    val trackpadSensitivity: Float = 1.25f,
    val autoSyncClipboard: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true
)

sealed interface RemoteViewerUiEvent {
    data class ShowToast(val message: String) : RemoteViewerUiEvent
    data class RemoteClipboardReceived(val text: String) : RemoteViewerUiEvent
    data object RequestOrientationToggle : RemoteViewerUiEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RemoteViewerViewModel @Inject constructor(
    private val viewerSessionManager: ViewerSessionManager,
    private val hostRepository: HostRepository,
    private val hostMonitorManager: HostMonitorManager,
    private val settingsRepository: SettingsRepository,
    private val coordinator: AppSessionCoordinator
) : ViewModel() {

    private val overlayState = MutableStateFlow(ViewerOverlaySlice())
    private var lastPolledHostId: String? = null
    private var lastPollingSignature: TelemetryPollingTarget? = null

    private val _events = MutableSharedFlow<RemoteViewerUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<RemoteViewerUiEvent> = _events.asSharedFlow()

    private val resolvedActiveSessionId: StateFlow<String?> = combine(
        viewerSessionManager.sessions,
        coordinator.activeViewerSessionId
    ) { sessionsMap, requestedId ->
        when {
            requestedId != null && sessionsMap.containsKey(requestedId) -> requestedId
            else -> sessionsMap.keys.firstOrNull()
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null
    )

    val activeFrameBuffer: StateFlow<ViewerFrameBuffer?> = resolvedActiveSessionId
        .flatMapLatest { sessionId ->
            if (sessionId == null) flowOf(null)
            else viewerSessionManager.observeFrameBuffer(sessionId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    val uiState: StateFlow<RemoteViewerUiState> = combine(
        combine(
            viewerSessionManager.sessions,
            resolvedActiveSessionId,
            hostMonitorManager.hostTelemetry
        ) { sessionsMap, activeId, telemetryMap ->
            val enrichedSessions = sessionsMap.values.map { session ->
                val liveTelemetry = telemetryMap[session.hostId]
                if (liveTelemetry != null && liveTelemetry.hasMetrics) {
                    session.copy(telemetry = liveTelemetry)
                } else {
                    session
                }
            }
            val activeSession = enrichedSessions.firstOrNull { it.sessionId == activeId }
            ViewerSessionSlice(enrichedSessions, activeId, activeSession)
        },
        combine(
            hostRepository.observeHosts(),
            hostMonitorManager.hostStatuses,
            viewerSessionManager.sessions,
            resolvedActiveSessionId
        ) { hosts, statuses, sessionsMap, activeId ->
            hosts.mapNotNull { host ->
                val endpoint = EndpointResolver.resolveEndpoint(host)
                if (!endpoint.hasViewerUri) return@mapNotNull null
                val status = statuses[host.id] ?: HostStatus.UNKNOWN
                if (status == HostStatus.STOPPED) return@mapNotNull null
                val matchingSession = sessionsMap.values.firstOrNull { it.hostId == host.id }
                val availability = when {
                    matchingSession != null && matchingSession.sessionId == activeId -> ViewerHostAvailability.ACTIVE
                    matchingSession != null -> ViewerHostAvailability.OPEN
                    else -> ViewerHostAvailability.AVAILABLE
                }
                ViewerCompatibleHost(
                    host = host,
                    resolvedEndpoint = endpoint,
                    availability = availability,
                    existingSessionId = matchingSession?.sessionId
                )
            }
        },
        overlayState,
        settingsRepository.observeSettings()
    ) { sessionSlice, compatibleHosts, overlay, settings ->
        RemoteViewerUiState(
            sessions = sessionSlice.sessions,
            activeSessionId = sessionSlice.activeSessionId,
            activeSession = sessionSlice.activeSession,
            activeFrameBuffer = null,
            compatibleOnlineHosts = compatibleHosts,
            isInstancePickerOpen = overlay.isInstancePickerOpen,
            isKeyboardVisible = overlay.isKeyboardVisible,
            activeRibbonModifiers = overlay.activeRibbonModifiers,
            isFullscreen = overlay.isFullscreen && sessionSlice.activeSession != null,
            isFullscreenControlsVisible = overlay.isFullscreenControlsVisible,
            isExtraMenuOpen = overlay.isExtraMenuOpen,
            trackpadSensitivity = settings.trackpadSensitivity,
            autoSyncClipboard = settings.autoSyncClipboard,
            hapticFeedbackEnabled = settings.extraKeysHapticFeedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = RemoteViewerUiState()
    )

    init {
        viewModelScope.launch {
            resolvedActiveSessionId.collect { activeId ->
                viewerSessionManager.setActiveSession(activeId)
            }
        }

        viewModelScope.launch {
            combine(
                resolvedActiveSessionId,
                viewerSessionManager.sessions,
                hostRepository.observeHosts(),
                settingsRepository.observeSettings()
            ) { activeId, sessionsMap, hosts, settings ->
                val session = activeId?.let { sessionsMap[it] }
                val host = session?.let { s -> hosts.firstOrNull { it.id == s.hostId } }
                if (activeId != null && host != null) {
                    TelemetryPollingTarget(
                        sessionId = activeId,
                        host = host,
                        telemetryIntervalSec = settings.telemetryIntervalSec,
                        connectionTimeoutSec = settings.connectionTimeoutSec,
                        strictHostKeyVerification = settings.strictHostKeyVerification
                    )
                } else {
                    null
                }
            }
                .distinctUntilChanged()
                .collect { target ->
                    syncTelemetryPolling(target)
                }
        }

        viewModelScope.launch {
            viewerSessionManager.observeRemoteClipboard().collect { (sessionId, text) ->
                val settings = settingsRepository.getSettings()
                if (settings.autoSyncClipboard && sessionId == resolvedActiveSessionId.value) {
                    _events.emit(RemoteViewerUiEvent.RemoteClipboardReceived(text))
                }
            }
        }
    }

    override fun onCleared() {
        lastPolledHostId?.let { hostMonitorManager.stopViewerTelemetryPolling(it) }
        super.onCleared()
    }

    fun selectSession(sessionId: String) {
        coordinator.selectViewerSession(sessionId)
        overlayState.update { it.copy(isInstancePickerOpen = false) }
    }

    fun closeSession(sessionId: String) {
        viewModelScope.launch {
            viewerSessionManager.closeSession(sessionId)
            val remaining = viewerSessionManager.sessions.value.keys
            if (coordinator.activeViewerSessionId.value == sessionId) {
                coordinator.selectViewerSession(remaining.firstOrNull())
            }
            if (remaining.isEmpty()) {
                overlayState.update { it.copy(isFullscreen = false, isKeyboardVisible = false) }
            }
            val msg = "Sesión Remote Viewer cerrada"
            coordinator.showToast(msg)
            _events.emit(RemoteViewerUiEvent.ShowToast(msg))
        }
    }

    fun closeActiveSession() {
        val activeId = uiState.value.activeSessionId ?: return
        closeSession(activeId)
    }

    fun openHostInViewer(hostId: String) {
        overlayState.update { it.copy(isInstancePickerOpen = false) }
        val existing = viewerSessionManager.sessions.value.values.firstOrNull { it.hostId == hostId }
        if (existing != null &&
            (existing.status == ViewerSessionStatus.CONNECTED || existing.status == ViewerSessionStatus.CONNECTING)
        ) {
            coordinator.selectViewerSession(existing.sessionId)
            return
        }
        viewModelScope.launch {
            if (existing != null) {
                viewerSessionManager.closeSession(existing.sessionId)
            }
            coordinator.connect(hostId = hostId, protocol = ConnectionProtocol.VIEWER)
        }
    }

    fun setInstancePickerOpen(open: Boolean) {
        overlayState.update { it.copy(isInstancePickerOpen = open, isExtraMenuOpen = false) }
    }

    fun toggleInputMode() {
        val active = uiState.value.activeSession ?: return
        val next = if (active.inputMode == RemoteInputMode.TRACKPAD) {
            RemoteInputMode.DIRECT
        } else {
            RemoteInputMode.TRACKPAD
        }
        viewerSessionManager.setInputMode(active.sessionId, next)
        val label = if (next == RemoteInputMode.TRACKPAD) "Trackpad" else "Directo"
        coordinator.showToast("Modo de entrada: $label")
    }

    fun toggleScaleMode() {
        val active = uiState.value.activeSession ?: return
        val next = if (active.scaleMode == ViewerScaleMode.FIT) {
            ViewerScaleMode.NATIVE_1_TO_1
        } else {
            ViewerScaleMode.FIT
        }
        viewerSessionManager.setScaleMode(active.sessionId, next)
        overlayState.update { it.copy(isExtraMenuOpen = false) }
        val label = if (next == ViewerScaleMode.FIT) "Ajustar" else "1:1 Nativo"
        coordinator.showToast("Escala: $label")
    }

    fun toggleKeyboard() {
        overlayState.update {
            val nextVisible = !it.isKeyboardVisible
            it.copy(
                isKeyboardVisible = nextVisible,
                activeRibbonModifiers = if (nextVisible) it.activeRibbonModifiers else emptySet()
            )
        }
    }

    fun dismissKeyboard() {
        overlayState.update {
            it.copy(isKeyboardVisible = false, activeRibbonModifiers = emptySet())
        }
    }

    fun toggleRibbonModifier(modifier: RemoteKeyCode) {
        if (modifier !in STICKY_RIBBON_MODIFIERS) return
        overlayState.update { current ->
            val next = if (modifier in current.activeRibbonModifiers) {
                current.activeRibbonModifiers - modifier
            } else {
                current.activeRibbonModifiers + modifier
            }
            current.copy(activeRibbonModifiers = next)
        }
    }

    fun sendRibbonKey(key: RemoteKeyCode) {
        if (key in STICKY_RIBBON_MODIFIERS) {
            toggleRibbonModifier(key)
            return
        }
        val activeId = uiState.value.activeSessionId ?: return
        val modifiers = overlayState.value.activeRibbonModifiers
        overlayState.update { it.copy(activeRibbonModifiers = emptySet()) }
        viewModelScope.launch {
            viewerSessionManager.sendKeyTap(activeId, key, modifiers)
        }
    }

    fun sendDirectText(text: String) {
        val activeId = uiState.value.activeSessionId ?: return
        if (text.isEmpty()) return
        val modifiers = overlayState.value.activeRibbonModifiers
        overlayState.update { it.copy(activeRibbonModifiers = emptySet()) }
        viewModelScope.launch {
            for (mod in modifiers) {
                viewerSessionManager.sendKeyEvent(activeId, mod, pressed = true)
            }
            viewerSessionManager.sendText(activeId, text)
            for (mod in modifiers) {
                viewerSessionManager.sendKeyEvent(activeId, mod, pressed = false)
            }
        }
    }

    fun sendHardwareKeyTap(key: RemoteKeyCode, hardwareModifiers: Set<RemoteKeyCode>) {
        val activeId = uiState.value.activeSessionId ?: return
        val combinedModifiers = hardwareModifiers + overlayState.value.activeRibbonModifiers
        if (overlayState.value.activeRibbonModifiers.isNotEmpty()) {
            overlayState.update { it.copy(activeRibbonModifiers = emptySet()) }
        }
        viewModelScope.launch {
            viewerSessionManager.sendKeyTap(activeId, key, combinedModifiers)
        }
    }

    fun sendHardwareTextWithModifiers(text: String, hardwareModifiers: Set<RemoteKeyCode>) {
        val activeId = uiState.value.activeSessionId ?: return
        if (text.isEmpty()) return
        val combinedModifiers = hardwareModifiers + overlayState.value.activeRibbonModifiers
        if (overlayState.value.activeRibbonModifiers.isNotEmpty()) {
            overlayState.update { it.copy(activeRibbonModifiers = emptySet()) }
        }
        viewModelScope.launch {
            val ordered = combinedModifiers.toList()
            for (mod in ordered) {
                viewerSessionManager.sendKeyEvent(activeId, mod, pressed = true)
            }
            viewerSessionManager.sendText(activeId, text)
            for (mod in ordered.asReversed()) {
                viewerSessionManager.sendKeyEvent(activeId, mod, pressed = false)
            }
        }
    }

    fun sendMouseAction(action: RemoteMouseAction) {
        val activeId = uiState.value.activeSessionId ?: return
        viewModelScope.launch {
            viewerSessionManager.sendMouseAction(activeId, action)
        }
    }

    fun sendMouseActionAt(action: RemoteMouseAction, xNormalized: Float, yNormalized: Float) {
        val activeId = uiState.value.activeSessionId ?: return
        viewModelScope.launch {
            viewerSessionManager.sendMouseActionAt(activeId, action, xNormalized, yNormalized)
        }
    }

    fun moveCursorRelative(dxNormalized: Float, dyNormalized: Float) {
        val activeId = uiState.value.activeSessionId ?: return
        viewerSessionManager.moveCursorRelative(
            sessionId = activeId,
            dxNormalized = dxNormalized,
            dyNormalized = dyNormalized,
            sensitivity = uiState.value.trackpadSensitivity
        )
    }

    fun moveCursorAbsolute(xNormalized: Float, yNormalized: Float) {
        val activeId = uiState.value.activeSessionId ?: return
        viewerSessionManager.moveCursorAbsolute(activeId, xNormalized, yNormalized)
    }

    fun sendKeyCombo(combo: RemoteKeyCombo) {
        val activeId = uiState.value.activeSessionId ?: return
        overlayState.update { it.copy(isExtraMenuOpen = false) }
        viewModelScope.launch {
            viewerSessionManager.sendKeyCombo(activeId, combo)
            val label = when (combo) {
                RemoteKeyCombo.CTRL_ALT_DEL -> "Ctrl + Alt + Supr enviado"
                RemoteKeyCombo.ALT_TAB -> "Alt + Tab enviado"
            }
            coordinator.showToast(label)
        }
    }

    fun syncClipboardToRemote(text: String) {
        val activeId = uiState.value.activeSessionId ?: return
        overlayState.update { it.copy(isExtraMenuOpen = false) }
        viewModelScope.launch {
            viewerSessionManager.syncClipboardToRemote(activeId, text)
            coordinator.showToast("Portapapeles sincronizado")
        }
    }

    fun enterFullscreen() {
        if (uiState.value.activeSession == null) return
        overlayState.update {
            it.copy(
                isFullscreen = true,
                isFullscreenControlsVisible = true,
                isExtraMenuOpen = false,
                isInstancePickerOpen = false
            )
        }
    }

    fun exitFullscreen() {
        overlayState.update {
            it.copy(isFullscreen = false, isFullscreenControlsVisible = true)
        }
    }

    fun toggleFullscreenControls() {
        overlayState.update {
            it.copy(isFullscreenControlsVisible = !it.isFullscreenControlsVisible)
        }
    }

    fun setExtraMenuOpen(open: Boolean) {
        overlayState.update { it.copy(isExtraMenuOpen = open, isInstancePickerOpen = false) }
    }

    fun requestRotateScreen() {
        overlayState.update { it.copy(isExtraMenuOpen = false) }
        _events.tryEmit(RemoteViewerUiEvent.RequestOrientationToggle)
    }

    fun navigateToHosts() {
        coordinator.selectTab(TesshTab.HOSTS)
    }

    private suspend fun syncTelemetryPolling(target: TelemetryPollingTarget?) {
        if (target == lastPollingSignature) return
        val previousHostId = lastPolledHostId
        val nextHostId = target?.host?.id
        if (previousHostId != null && (nextHostId == null || previousHostId != nextHostId)) {
            hostMonitorManager.stopViewerTelemetryPolling(previousHostId)
            lastPolledHostId = null
        }
        lastPollingSignature = target
        if (target != null) {
            val settings = settingsRepository.getSettings()
            val sessionCreds = viewerSessionManager.getSessionTelemetryCredentials(target.sessionId)
            try {
                hostMonitorManager.startViewerTelemetryPolling(
                    hostId = target.host.id,
                    host = target.host,
                    credentials = sessionCreds,
                    settings = settings
                )
            } finally {
                sessionCreds?.clear()
            }
            lastPolledHostId = target.host.id
        }
    }

    private data class TelemetryPollingTarget(
        val sessionId: String,
        val host: HostConfig,
        val telemetryIntervalSec: Int,
        val connectionTimeoutSec: Int,
        val strictHostKeyVerification: Boolean
    )

    private data class ViewerSessionSlice(
        val sessions: List<ViewerSessionState>,
        val activeSessionId: String?,
        val activeSession: ViewerSessionState?
    )

    private data class ViewerOverlaySlice(
        val isInstancePickerOpen: Boolean = false,
        val isKeyboardVisible: Boolean = false,
        val activeRibbonModifiers: Set<RemoteKeyCode> = emptySet(),
        val isFullscreen: Boolean = false,
        val isFullscreenControlsVisible: Boolean = true,
        val isExtraMenuOpen: Boolean = false
    )

    companion object {
        val STICKY_RIBBON_MODIFIERS = setOf(
            RemoteKeyCode.CTRL,
            RemoteKeyCode.SHIFT,
            RemoteKeyCode.ALT,
            RemoteKeyCode.WIN
        )
    }
}
