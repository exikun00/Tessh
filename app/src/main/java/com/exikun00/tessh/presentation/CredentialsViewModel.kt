package com.exikun00.tessh.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.toUserMessage
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.usecase.GenerateSshKeyUseCase
import com.exikun00.tessh.domain.usecase.UpdateHostAuthUseCase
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

enum class CredentialsSubTab {
    PASSWORDS,
    SSH_KEYS
}

data class HostCredentialItem(
    val host: HostConfig,
    val resolvedEndpoint: ResolvedEndpoint,
    val authSummary: String,
    val hasSavedPassword: Boolean,
    val keyName: String?
)

data class CredentialsUiState(
    val selectedSubTab: CredentialsSubTab = CredentialsSubTab.PASSWORDS,
    val hostCredentials: List<HostCredentialItem> = emptyList(),
    val sshKeys: List<SshKeyRecord> = emptyList(),
    val requireBiometric: Boolean = false,
    val editingHostCredential: HostCredentialItem? = null,
    val isGenerateKeyModalOpen: Boolean = false,
    val isGeneratingKey: Boolean = false
)

sealed interface CredentialsUiEvent {
    data class ShowToast(val message: String) : CredentialsUiEvent
    data class CopyToClipboard(val label: String, val text: String) : CredentialsUiEvent
}

@HiltViewModel
class CredentialsViewModel @Inject constructor(
    private val hostRepository: HostRepository,
    private val sshKeyRepository: SshKeyRepository,
    private val settingsRepository: SettingsRepository,
    private val secureVault: SecureVault,
    private val updateHostAuthUseCase: UpdateHostAuthUseCase,
    private val generateSshKeyUseCase: GenerateSshKeyUseCase,
    private val coordinator: AppSessionCoordinator
) : ViewModel() {

    private val selectedSubTab = MutableStateFlow(CredentialsSubTab.PASSWORDS)
    private val editingHostId = MutableStateFlow<String?>(null)
    private val isGenerateKeyModalOpen = MutableStateFlow(false)
    private val isGeneratingKey = MutableStateFlow(false)

    private val _events = MutableSharedFlow<CredentialsUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CredentialsUiEvent> = _events.asSharedFlow()

    val uiState: StateFlow<CredentialsUiState> = combine(
        combine(
            hostRepository.observeHosts(),
            sshKeyRepository.observeKeys(),
            settingsRepository.observeSettings()
        ) { hosts, keys, settings ->
            val keysById = keys.associateBy { it.id }
            val items = hosts.map { host ->
                val endpoint = EndpointResolver.resolveEndpoint(host)
                val keyName = host.authKeyId?.let { keysById[it]?.name }
                val hasPassword = host.authType == AuthType.PASSWORD &&
                    secureVault.hasHostPassword(host.id)
                val summary = when (host.authType) {
                    AuthType.KEY -> "Llave: ${keyName ?: "No asignada"}"
                    AuthType.PASSWORD -> if (hasPassword) "Contraseña: ••••••••" else "Contraseña: Sin guardar"
                    AuthType.PROMPT -> "Sin guardar (pedir al conectar)"
                }
                HostCredentialItem(
                    host = host,
                    resolvedEndpoint = endpoint,
                    authSummary = summary,
                    hasSavedPassword = hasPassword,
                    keyName = keyName
                )
            }
            Triple(items, keys, settings.requireBiometricForCredentials)
        },
        selectedSubTab,
        editingHostId,
        isGenerateKeyModalOpen,
        isGeneratingKey
    ) { (items, keys, requireBiometric), subTab, editId, genModalOpen, generating ->
        CredentialsUiState(
            selectedSubTab = subTab,
            hostCredentials = items,
            sshKeys = keys,
            requireBiometric = requireBiometric,
            editingHostCredential = editId?.let { id -> items.firstOrNull { it.host.id == id } },
            isGenerateKeyModalOpen = genModalOpen,
            isGeneratingKey = generating
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CredentialsUiState()
    )

    fun selectSubTab(tab: CredentialsSubTab) {
        selectedSubTab.value = tab
    }

    fun openEditCredential(item: HostCredentialItem) {
        editingHostId.value = item.host.id
    }

    fun dismissEditCredential() {
        editingHostId.value = null
    }

    fun saveHostCredential(
        hostId: String,
        authType: AuthType,
        authKeyId: String? = null,
        password: CharArray? = null
    ) {
        viewModelScope.launch {
            when (val result = updateHostAuthUseCase(hostId, authType, authKeyId, password)) {
                is TesshResult.Success -> {
                    editingHostId.value = null
                    val msg = "Credencial actualizada"
                    coordinator.showToast(msg)
                    _events.emit(CredentialsUiEvent.ShowToast(msg))
                }

                is TesshResult.Failure -> {
                    val msg = result.error.toUserMessage()
                    coordinator.showToast(msg)
                    _events.emit(CredentialsUiEvent.ShowToast(msg))
                }
            }
        }
    }

    fun openGenerateKeyModal() {
        isGenerateKeyModalOpen.value = true
    }

    fun dismissGenerateKeyModal() {
        if (!isGeneratingKey.value) {
            isGenerateKeyModalOpen.value = false
        }
    }

    fun generateSshKey(name: String, algorithm: SshKeyAlgorithm) {
        if (isGeneratingKey.value) return
        viewModelScope.launch {
            isGeneratingKey.value = true
            try {
                when (val result = generateSshKeyUseCase(name, algorithm)) {
                    is TesshResult.Success -> {
                        isGenerateKeyModalOpen.value = false
                        val msg = "Llave ${result.data.algorithm.label} '${result.data.name}' generada"
                        coordinator.showToast(msg)
                        _events.emit(CredentialsUiEvent.ShowToast(msg))
                    }

                    is TesshResult.Failure -> {
                        val msg = result.error.toUserMessage()
                        coordinator.showToast(msg)
                        _events.emit(CredentialsUiEvent.ShowToast(msg))
                    }
                }
            } finally {
                isGeneratingKey.value = false
            }
        }
    }

    fun deleteSshKey(keyId: String) {
        viewModelScope.launch {
            val alias = sshKeyRepository.getPrivateKeyAlias(keyId)
            if (alias != null) {
                secureVault.deletePrivateKey(alias)
            }
            sshKeyRepository.deleteKey(keyId)
            val msg = "Llave SSH eliminada"
            coordinator.showToast(msg)
            _events.emit(CredentialsUiEvent.ShowToast(msg))
        }
    }

    fun copyPublicKey(key: SshKeyRecord) {
        viewModelScope.launch {
            _events.emit(
                CredentialsUiEvent.CopyToClipboard(
                    label = key.name,
                    text = key.publicKeyOpenSsh
                )
            )
            val msg = "Clave pública '${key.name}' copiada"
            coordinator.showToast(msg)
            _events.emit(CredentialsUiEvent.ShowToast(msg))
        }
    }
}
