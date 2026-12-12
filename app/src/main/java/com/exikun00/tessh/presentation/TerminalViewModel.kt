package com.exikun00.tessh.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.logic.TerminalInputMapper
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.ConnectionProtocol
import com.exikun00.tessh.domain.model.SshSessionState
import com.exikun00.tessh.domain.model.StickyModifiers
import com.exikun00.tessh.domain.model.TerminalKey
import com.exikun00.tessh.domain.model.toUserMessage
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.domain.repository.SnippetRepository
import com.exikun00.tessh.domain.usecase.ConnectHostOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TerminalUiState(
    val sessions: List<SshSessionState> = emptyList(),
    val activeSessionId: String? = null,
    val activeSession: SshSessionState? = null,
    val snippets: List<CommandSnippet> = emptyList(),
    val stickyModifiers: StickyModifiers = StickyModifiers(),
    val fontSizeSp: Int = 13,
    val keepScreenOn: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val isAddSnippetModalOpen: Boolean = false,
    val snippetPendingDelete: CommandSnippet? = null
)

sealed interface TerminalUiEvent {
    data class ShowToast(val message: String) : TerminalUiEvent
}

@HiltViewModel
class TerminalViewModel @Inject constructor(
    private val sshSessionManager: SshSessionManager,
    private val snippetRepository: SnippetRepository,
    private val settingsRepository: SettingsRepository,
    private val inputMapper: TerminalInputMapper,
    private val coordinator: AppSessionCoordinator
) : ViewModel() {

    private val stickyModifiers = MutableStateFlow(StickyModifiers())
    private val isAddSnippetModalOpen = MutableStateFlow(false)
    private val snippetPendingDelete = MutableStateFlow<CommandSnippet?>(null)

    private val _events = MutableSharedFlow<TerminalUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<TerminalUiEvent> = _events.asSharedFlow()

    val uiState: StateFlow<TerminalUiState> = combine(
        combine(
            sshSessionManager.sessions,
            coordinator.activeTerminalSessionId,
            snippetRepository.observeSnippets(),
            settingsRepository.observeSettings()
        ) { sessionsMap, requestedActiveId, snippets, settings ->
            val sessionList = sessionsMap.values.toList()
            val resolvedActiveId = when {
                requestedActiveId != null && sessionsMap.containsKey(requestedActiveId) -> requestedActiveId
                else -> sessionList.firstOrNull()?.sessionId
            }
            TerminalCoreSlice(
                sessions = sessionList,
                activeSessionId = resolvedActiveId,
                activeSession = resolvedActiveId?.let { sessionsMap[it] },
                snippets = snippets,
                fontSizeSp = settings.terminalFontSizeSp,
                keepScreenOn = settings.keepScreenOnDuringSession,
                hapticFeedbackEnabled = settings.extraKeysHapticFeedback
            )
        },
        stickyModifiers,
        isAddSnippetModalOpen,
        snippetPendingDelete
    ) { core, modifiers, addModalOpen, deletePending ->
        TerminalUiState(
            sessions = core.sessions,
            activeSessionId = core.activeSessionId,
            activeSession = core.activeSession,
            snippets = core.snippets,
            stickyModifiers = modifiers,
            fontSizeSp = core.fontSizeSp,
            keepScreenOn = core.keepScreenOn,
            hapticFeedbackEnabled = core.hapticFeedbackEnabled,
            isAddSnippetModalOpen = addModalOpen,
            snippetPendingDelete = deletePending
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TerminalUiState()
    )

    fun selectSession(sessionId: String) {
        coordinator.selectTerminalSession(sessionId)
    }

    fun closeSession(sessionId: String) {
        viewModelScope.launch {
            sshSessionManager.closeSession(sessionId)
            val remaining = sshSessionManager.sessions.value.keys
            if (coordinator.activeTerminalSessionId.value == sessionId) {
                coordinator.selectTerminalSession(remaining.firstOrNull())
            }
            val msg = "Sesión SSH cerrada"
            coordinator.showToast(msg)
            _events.emit(TerminalUiEvent.ShowToast(msg))
        }
    }

    fun closeActiveSession() {
        val activeId = uiState.value.activeSessionId ?: return
        closeSession(activeId)
    }

    fun reconnectActiveSession() {
        val active = uiState.value.activeSession ?: return
        viewModelScope.launch {
            when (val outcome = coordinator.reconnectSsh(active.sessionId, active.hostId)) {
                is ConnectHostOutcome.Connected -> {
                    _events.emit(TerminalUiEvent.ShowToast("Sesión SSH reconectada"))
                }

                is ConnectHostOutcome.Failed -> {
                    _events.emit(TerminalUiEvent.ShowToast(outcome.error.toUserMessage()))
                }

                is ConnectHostOutcome.RequirePasswordPrompt,
                is ConnectHostOutcome.HostKeyMismatchWarning -> Unit
            }
        }
    }

    fun toggleShift() {
        stickyModifiers.update { it.toggleShift() }
    }

    fun toggleCtrl() {
        stickyModifiers.update { it.toggleCtrl() }
    }

    fun toggleAlt() {
        stickyModifiers.update { it.toggleAlt() }
    }

    fun clearStickyModifiers() {
        stickyModifiers.value = StickyModifiers()
    }

    fun onTerminalKeyPress(key: TerminalKey) {
        val active = uiState.value.activeSession ?: return
        val mapped = inputMapper.mapKey(
            key = key,
            modifiers = stickyModifiers.value,
            applicationCursorKeys = active.screenBuffer.applicationCursorKeys
        )
        stickyModifiers.value = mapped.updatedModifiers
        if (mapped.bytes.isNotEmpty()) {
            viewModelScope.launch {
                sshSessionManager.sendInput(active.sessionId, mapped.bytes)
            }
        }
    }

    fun onDirectCharInput(char: Char) {
        val active = uiState.value.activeSession ?: return
        val mapped = inputMapper.mapChar(char, stickyModifiers.value)
        stickyModifiers.value = mapped.updatedModifiers
        if (mapped.bytes.isNotEmpty()) {
            viewModelScope.launch {
                sshSessionManager.sendInput(active.sessionId, mapped.bytes)
            }
        }
    }

    fun onDirectTextInput(text: String) {
        val active = uiState.value.activeSession ?: return
        if (text.isEmpty()) return
        val mapped = inputMapper.mapText(text, stickyModifiers.value)
        stickyModifiers.value = mapped.updatedModifiers
        if (mapped.bytes.isNotEmpty()) {
            viewModelScope.launch {
                sshSessionManager.sendInput(active.sessionId, mapped.bytes)
            }
        }
    }

    fun onPasteText(text: String) {
        val active = uiState.value.activeSession ?: return
        if (text.isEmpty()) return
        val bytes = inputMapper.mapPaste(
            text = text,
            bracketedPasteMode = active.screenBuffer.bracketedPasteMode
        )
        if (bytes.isNotEmpty()) {
            viewModelScope.launch {
                sshSessionManager.sendInput(active.sessionId, bytes)
            }
        }
    }

    fun runSnippet(snippet: CommandSnippet) {
        val active = uiState.value.activeSession ?: return
        viewModelScope.launch {
            sshSessionManager.sendInput(active.sessionId, inputMapper.mapSnippet(snippet))
        }
    }

    fun openAddSnippetModal() {
        isAddSnippetModalOpen.value = true
    }

    fun dismissAddSnippetModal() {
        isAddSnippetModalOpen.value = false
    }

    fun addSnippet(label: String, command: String) {
        val cleanLabel = label.trim()
        val cleanCommand = command.trim()
        if (cleanLabel.isEmpty() || cleanCommand.isEmpty()) {
            coordinator.showToast("Completa el nombre y el comando del atajo")
            return
        }
        viewModelScope.launch {
            snippetRepository.addSnippet(cleanLabel, cleanCommand)
            isAddSnippetModalOpen.value = false
            val msg = "Atajo '$cleanLabel' guardado"
            coordinator.showToast(msg)
            _events.emit(TerminalUiEvent.ShowToast(msg))
        }
    }

    fun requestDeleteSnippet(snippet: CommandSnippet) {
        snippetPendingDelete.value = snippet
    }

    fun dismissDeleteSnippet() {
        snippetPendingDelete.value = null
    }

    fun confirmDeleteSnippet() {
        val target = snippetPendingDelete.value ?: return
        snippetPendingDelete.value = null
        viewModelScope.launch {
            snippetRepository.deleteSnippet(target.id)
            val msg = "Atajo '${target.label}' eliminado"
            coordinator.showToast(msg)
            _events.emit(TerminalUiEvent.ShowToast(msg))
        }
    }

    fun resizeActiveTerminal(cols: Int, rows: Int, widthPx: Int = 0, heightPx: Int = 0) {
        val activeId = uiState.value.activeSessionId ?: return
        if (cols <= 0 || rows <= 0) return
        viewModelScope.launch {
            sshSessionManager.resizeTerminal(activeId, cols, rows, widthPx, heightPx)
        }
    }

    fun setFontSizeSp(sizeSp: Int) {
        val clamped = sizeSp.coerceIn(
            com.exikun00.tessh.domain.model.AppSettings.MIN_TERMINAL_FONT_SIZE_SP,
            com.exikun00.tessh.domain.model.AppSettings.MAX_TERMINAL_FONT_SIZE_SP
        )
        if (clamped == uiState.value.fontSizeSp) return
        viewModelScope.launch {
            settingsRepository.updateSettings { it.copy(terminalFontSizeSp = clamped) }
        }
    }

    fun notifyTextCopied() {
        val msg = "Texto copiado"
        coordinator.showToast(msg)
        viewModelScope.launch {
            _events.emit(TerminalUiEvent.ShowToast(msg))
        }
    }

    fun openViewerForActiveSession() {
        val active = uiState.value.activeSession ?: return
        if (active.effectiveViewerUri.isBlank()) {
            coordinator.showToast("Este equipo no tiene URI de Remote Viewer configurada")
            return
        }
        viewModelScope.launch {
            coordinator.connect(hostId = active.hostId, protocol = ConnectionProtocol.VIEWER)
        }
    }

    fun navigateToHosts() {
        coordinator.selectTab(TesshTab.HOSTS)
    }

    private data class TerminalCoreSlice(
        val sessions: List<SshSessionState>,
        val activeSessionId: String?,
        val activeSession: SshSessionState?,
        val snippets: List<CommandSnippet>,
        val fontSizeSp: Int,
        val keepScreenOn: Boolean,
        val hapticFeedbackEnabled: Boolean
    )
}
