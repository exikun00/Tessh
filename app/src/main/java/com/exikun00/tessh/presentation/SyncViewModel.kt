package com.exikun00.tessh.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exikun00.tessh.data.sync.SyncMetadataStore
import com.exikun00.tessh.domain.sync.DiscoveredSyncDevice
import com.exikun00.tessh.domain.sync.SyncCategory
import com.exikun00.tessh.domain.sync.SyncDeviceIdentity
import com.exikun00.tessh.domain.sync.SyncPeerSummary
import com.exikun00.tessh.domain.sync.SyncResolution
import com.exikun00.tessh.domain.sync.SyncSessionCoordinator
import com.exikun00.tessh.domain.sync.SyncSessionState
import com.exikun00.tessh.domain.sync.SyncSide
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SyncUiState(
    val isModalOpen: Boolean = false,
    val localIdentity: SyncDeviceIdentity = SyncDeviceIdentity("", ""),
    val knownPeers: List<SyncPeerSummary> = emptyList(),
    val selectedCategories: Set<SyncCategory> = SyncCategory.entries.toSet(),
    val sessionState: SyncSessionState = SyncSessionState.Idle
)

@HiltViewModel
class SyncViewModel @Inject constructor(
    private val syncCoordinator: SyncSessionCoordinator,
    private val metadataStore: SyncMetadataStore
) : ViewModel() {

    private val isModalOpen = MutableStateFlow(false)

    val uiState: StateFlow<SyncUiState> = combine(
        isModalOpen,
        metadataStore.observeIdentity(),
        metadataStore.observePeers(),
        syncCoordinator.selectedCategories,
        syncCoordinator.state
    ) { modalOpen, identity, peers, categories, sessionState ->
        SyncUiState(
            isModalOpen = modalOpen,
            localIdentity = identity,
            knownPeers = peers,
            selectedCategories = categories,
            sessionState = sessionState
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SyncUiState()
    )

    init {
        viewModelScope.launch {
            metadataStore.getOrCreateIdentity()
        }
    }

    fun setLocalDeviceName(name: String) {
        viewModelScope.launch {
            metadataStore.setDeviceName(name)
        }
    }

    fun openSyncModal() {
        isModalOpen.value = true
        syncCoordinator.startDiscovery()
    }

    fun closeSyncModal() {
        val current = syncCoordinator.state.value
        val activeMidSession = current is SyncSessionState.AwaitingPairingConfirm ||
            current is SyncSessionState.ExchangingSnapshots ||
            current is SyncSessionState.ResolvingConflicts ||
            current is SyncSessionState.AwaitingDualCommitConfirm
        if (activeMidSession) {
            syncCoordinator.cancelSession("Sincronización cerrada por el usuario")
        }
        syncCoordinator.resetToIdle()
        isModalOpen.value = false
    }

    fun retryDiscovery() {
        syncCoordinator.startDiscovery()
    }

    fun toggleCategory(category: SyncCategory) {
        syncCoordinator.toggleCategory(category)
    }

    fun connectToDevice(device: DiscoveredSyncDevice) {
        syncCoordinator.connectToDevice(device)
    }

    fun connectManual(host: String, port: Int) {
        syncCoordinator.connectManual(host, port)
    }

    fun markBiometricVerified() {
        syncCoordinator.markBiometricVerified()
    }

    fun confirmPairing() {
        syncCoordinator.confirmPairing()
    }

    fun updateResolution(resolution: SyncResolution) {
        syncCoordinator.updateResolution(resolution)
    }

    fun applyQuickSideForHostConflict(conflictId: String, side: SyncSide) {
        syncCoordinator.applyQuickSideForHostConflict(conflictId, side)
    }

    fun applyQuickSideForAllSettings(side: SyncSide) {
        syncCoordinator.applyQuickSideForAllSettings(side)
    }

    fun proceedToCommitConfirmation() {
        syncCoordinator.proceedToCommitConfirmation()
    }

    fun confirmCommit() {
        syncCoordinator.confirmCommit()
    }

    fun cancelSession() {
        syncCoordinator.cancelSession()
    }

    override fun onCleared() {
        syncCoordinator.resetToIdle()
        super.onCleared()
    }
}
