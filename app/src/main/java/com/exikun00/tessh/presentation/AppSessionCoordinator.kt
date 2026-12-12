package com.exikun00.tessh.presentation

import com.exikun00.tessh.domain.model.ConnectionProtocol
import com.exikun00.tessh.domain.model.toUserMessage
import com.exikun00.tessh.domain.usecase.ConnectHostOutcome
import com.exikun00.tessh.domain.usecase.ConnectHostUseCase
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

enum class TesshTab {
    HOSTS,
    TERMINAL,
    VIEWER,
    CREDENTIALS
}

data class AuthPromptState(
    val hostId: String,
    val hostName: String,
    val sshUser: String,
    val effectiveIp: String,
    val protocol: ConnectionProtocol,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val reconnectSessionId: String? = null
)

data class HostKeyWarningState(
    val hostId: String,
    val hostName: String,
    val protocol: ConnectionProtocol,
    val hostAndPort: String,
    val expectedFingerprint: String,
    val actualFingerprint: String,
    val keyType: String,
    val reconnectSessionId: String? = null
)

@Singleton
class AppSessionCoordinator @Inject constructor(
    private val connectHostUseCase: ConnectHostUseCase
) {
    private val _selectedTab = MutableStateFlow(TesshTab.HOSTS)
    val selectedTab: StateFlow<TesshTab> = _selectedTab.asStateFlow()

    private val _isSettingsOpen = MutableStateFlow(false)
    val isSettingsOpen: StateFlow<Boolean> = _isSettingsOpen.asStateFlow()

    private val _activeTerminalSessionId = MutableStateFlow<String?>(null)
    val activeTerminalSessionId: StateFlow<String?> = _activeTerminalSessionId.asStateFlow()

    private val _activeViewerSessionId = MutableStateFlow<String?>(null)
    val activeViewerSessionId: StateFlow<String?> = _activeViewerSessionId.asStateFlow()

    private val _authPrompt = MutableStateFlow<AuthPromptState?>(null)
    val authPrompt: StateFlow<AuthPromptState?> = _authPrompt.asStateFlow()

    private val _hostKeyWarning = MutableStateFlow<HostKeyWarningState?>(null)
    val hostKeyWarning: StateFlow<HostKeyWarningState?> = _hostKeyWarning.asStateFlow()

    private val _connectingHostIds = MutableStateFlow<Set<String>>(emptySet())
    val connectingHostIds: StateFlow<Set<String>> = _connectingHostIds.asStateFlow()

    private val _toastMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toastMessages: SharedFlow<String> = _toastMessages.asSharedFlow()

    private var pendingHostKeyPassword: CharArray? = null
    private var pendingHostKeySavePassword: Boolean = false

    fun selectTab(tab: TesshTab) {
        _isSettingsOpen.value = false
        _selectedTab.value = tab
    }

    fun openSettings() {
        _isSettingsOpen.value = true
    }

    fun closeSettings() {
        _isSettingsOpen.value = false
    }

    fun selectTerminalSession(sessionId: String?) {
        _activeTerminalSessionId.value = sessionId
    }

    fun selectViewerSession(sessionId: String?) {
        _activeViewerSessionId.value = sessionId
    }

    fun showToast(message: String) {
        if (message.isNotBlank()) {
            _toastMessages.tryEmit(message)
        }
    }

    suspend fun connect(
        hostId: String,
        protocol: ConnectionProtocol
    ): ConnectHostOutcome {
        _connectingHostIds.update { it + hostId }
        return try {
            val outcome = connectHostUseCase(hostId = hostId, protocol = protocol)
            handleOutcome(outcome)
            outcome
        } finally {
            _connectingHostIds.update { it - hostId }
        }
    }

    suspend fun reconnectSsh(
        sessionId: String,
        hostId: String
    ): ConnectHostOutcome {
        _connectingHostIds.update { it + hostId }
        return try {
            val outcome = connectHostUseCase.reconnectSshSession(
                sessionId = sessionId,
                hostId = hostId
            )
            handleOutcome(outcome, reconnectSessionId = sessionId)
            outcome
        } finally {
            _connectingHostIds.update { it - hostId }
        }
    }

    suspend fun submitAuthPrompt(
        password: CharArray,
        savePassword: Boolean
    ): ConnectHostOutcome? {
        val prompt = _authPrompt.value ?: run {
            password.fill('\u0000')
            return null
        }

        _authPrompt.value = prompt.copy(isSubmitting = true, errorMessage = null)
        _connectingHostIds.update { it + prompt.hostId }

        val passwordCopyForHostKeyRetry = password.copyOf()
        return try {
            val outcome = if (prompt.reconnectSessionId != null && prompt.protocol == ConnectionProtocol.SSH) {
                connectHostUseCase.reconnectSshSession(
                    sessionId = prompt.reconnectSessionId,
                    hostId = prompt.hostId,
                    ephemeralPassword = password,
                    savePassword = savePassword
                )
            } else {
                connectHostUseCase(
                    hostId = prompt.hostId,
                    protocol = prompt.protocol,
                    ephemeralPassword = password,
                    savePassword = savePassword
                )
            }
            when (outcome) {
                is ConnectHostOutcome.Connected -> {
                    passwordCopyForHostKeyRetry.fill('\u0000')
                    _authPrompt.value = null
                    handleOutcome(outcome, reconnectSessionId = prompt.reconnectSessionId)
                }

                is ConnectHostOutcome.HostKeyMismatchWarning -> {
                    clearPendingHostKeyPassword()
                    pendingHostKeyPassword = passwordCopyForHostKeyRetry
                    pendingHostKeySavePassword = savePassword
                    _authPrompt.value = null
                    handleOutcome(outcome, reconnectSessionId = prompt.reconnectSessionId)
                }

                is ConnectHostOutcome.Failed -> {
                    passwordCopyForHostKeyRetry.fill('\u0000')
                    _authPrompt.value = prompt.copy(
                        isSubmitting = false,
                        errorMessage = outcome.error.toUserMessage()
                    )
                    showToast(outcome.error.toUserMessage())
                }

                is ConnectHostOutcome.RequirePasswordPrompt -> {
                    passwordCopyForHostKeyRetry.fill('\u0000')
                    _authPrompt.value = prompt.copy(isSubmitting = false)
                }
            }
            outcome
        } finally {
            _connectingHostIds.update { it - prompt.hostId }
        }
    }

    fun dismissAuthPrompt() {
        _authPrompt.value = null
    }

    suspend fun acceptHostKeyWarning(): ConnectHostOutcome? {
        val warning = _hostKeyWarning.value ?: return null
        _hostKeyWarning.value = null
        val passwordToUse = pendingHostKeyPassword
        val savePassword = pendingHostKeySavePassword
        pendingHostKeyPassword = null
        pendingHostKeySavePassword = false

        _connectingHostIds.update { it + warning.hostId }
        return try {
            val outcome = connectHostUseCase.trustHostKeyAndReconnect(
                hostId = warning.hostId,
                protocol = warning.protocol,
                hostAndPort = warning.hostAndPort,
                keyType = warning.keyType,
                fingerprintSha256 = warning.actualFingerprint,
                ephemeralPassword = passwordToUse,
                savePassword = savePassword,
                reconnectSessionId = warning.reconnectSessionId
            )
            handleOutcome(outcome, reconnectSessionId = warning.reconnectSessionId)
            outcome
        } finally {
            passwordToUse?.fill('\u0000')
            _connectingHostIds.update { it - warning.hostId }
        }
    }

    fun dismissHostKeyWarning() {
        clearPendingHostKeyPassword()
        _hostKeyWarning.value = null
    }

    private fun clearPendingHostKeyPassword() {
        pendingHostKeyPassword?.fill('\u0000')
        pendingHostKeyPassword = null
        pendingHostKeySavePassword = false
    }

    private fun handleOutcome(
        outcome: ConnectHostOutcome,
        reconnectSessionId: String? = null
    ) {
        when (outcome) {
            is ConnectHostOutcome.Connected -> {
                when (outcome.protocol) {
                    ConnectionProtocol.SSH -> {
                        _activeTerminalSessionId.value = outcome.sessionId
                        selectTab(TesshTab.TERMINAL)
                        showToast(
                            if (reconnectSessionId != null) "Sesión SSH reconectada" else "Sesión SSH conectada"
                        )
                    }

                    ConnectionProtocol.VIEWER -> {
                        _activeViewerSessionId.value = outcome.sessionId
                        selectTab(TesshTab.VIEWER)
                        showToast("Remote Viewer conectado")
                    }
                }
            }

            is ConnectHostOutcome.RequirePasswordPrompt -> {
                _authPrompt.value = AuthPromptState(
                    hostId = outcome.hostId,
                    hostName = outcome.hostName,
                    sshUser = outcome.sshUser,
                    effectiveIp = outcome.effectiveIp,
                    protocol = outcome.protocol,
                    reconnectSessionId = reconnectSessionId
                )
            }

            is ConnectHostOutcome.HostKeyMismatchWarning -> {
                _hostKeyWarning.value = HostKeyWarningState(
                    hostId = outcome.hostId,
                    hostName = outcome.hostName,
                    protocol = outcome.protocol,
                    hostAndPort = outcome.hostAndPort,
                    expectedFingerprint = outcome.expectedFingerprint,
                    actualFingerprint = outcome.actualFingerprint,
                    keyType = outcome.keyType,
                    reconnectSessionId = reconnectSessionId
                )
            }

            is ConnectHostOutcome.Failed -> {
                showToast(outcome.error.toUserMessage())
            }
        }
    }
}
