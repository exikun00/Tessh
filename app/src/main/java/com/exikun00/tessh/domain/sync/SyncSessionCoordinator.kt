package com.exikun00.tessh.domain.sync

import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.core.sync.crypto.SyncEphemeralKeyPair
import com.exikun00.tessh.core.sync.crypto.SyncHandshakeMaterial
import com.exikun00.tessh.core.sync.crypto.SyncSecureChannel
import com.exikun00.tessh.core.sync.protocol.SyncProtocol
import com.exikun00.tessh.core.sync.protocol.SyncWireMessage
import com.exikun00.tessh.data.sync.SyncMetadataStore
import com.exikun00.tessh.data.sync.SyncPlanApplier
import com.exikun00.tessh.data.sync.SyncSnapshotProvider
import com.exikun00.tessh.domain.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SyncSessionState {
    data object Idle : SyncSessionState

    data class Discovering(
        val localIdentity: SyncDeviceIdentity,
        val localAddresses: List<String>,
        val serverPort: Int,
        val discoveredDevices: List<DiscoveredSyncDevice>,
        val selectedCategories: Set<SyncCategory>
    ) : SyncSessionState

    data class Connecting(
        val targetName: String,
        val isInitiator: Boolean
    ) : SyncSessionState

    data class AwaitingPairingConfirm(
        val isInitiator: Boolean,
        val localDeviceName: String,
        val peerDeviceId: String,
        val peerDeviceName: String,
        val sasCode: String,
        val categories: Set<SyncCategory>,
        val localConfirmed: Boolean,
        val peerConfirmed: Boolean,
        val biometricRequired: Boolean,
        val biometricVerified: Boolean
    ) : SyncSessionState

    data class ExchangingSnapshots(
        val peerDeviceName: String
    ) : SyncSessionState

    data class ResolvingConflicts(
        val isInitiator: Boolean,
        val initiatorDeviceName: String,
        val responderDeviceName: String,
        val peerDeviceName: String,
        val conflicts: List<SyncConflict>,
        val resolutions: Map<String, SyncResolution>,
        val autoChangesCount: Int
    ) : SyncSessionState

    data class AwaitingDualCommitConfirm(
        val isInitiator: Boolean,
        val peerDeviceName: String,
        val plan: SyncMergePlan,
        val localConfirmed: Boolean,
        val peerConfirmed: Boolean,
        val canReturnToConflicts: Boolean
    ) : SyncSessionState

    data class Applying(
        val peerDeviceName: String
    ) : SyncSessionState

    data class Completed(
        val peerDeviceName: String,
        val plan: SyncMergePlan,
        val biometricSettingAdjusted: Boolean
    ) : SyncSessionState

    data class Failed(
        val message: String,
        val wasCancelled: Boolean = false
    ) : SyncSessionState
}

@Singleton
class SyncSessionCoordinator @Inject constructor(
    private val transportFactory: SyncTransportFactory,
    private val discoveryService: SyncDiscoveryService,
    private val metadataStore: SyncMetadataStore,
    private val snapshotProvider: SyncSnapshotProvider,
    private val diffEngine: SyncDiffEngine,
    private val planApplier: SyncPlanApplier,
    private val settingsRepository: SettingsRepository
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        if (throwable !is CancellationException) {
            _state.value = SyncSessionState.Failed(
                message = throwable.message ?: "Error inesperado durante la sincronización"
            )
            cleanupActiveSession()
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    private val _state = MutableStateFlow<SyncSessionState>(SyncSessionState.Idle)
    val state: StateFlow<SyncSessionState> = _state.asStateFlow()

    private val _selectedCategories = MutableStateFlow(SyncCategory.entries.toSet())
    val selectedCategories: StateFlow<Set<SyncCategory>> = _selectedCategories.asStateFlow()

    private var server: SyncServer? = null
    private var discoveryJob: Job? = null
    private var acceptJob: Job? = null
    private var sessionJob: Job? = null
    private var activeReaderJob: Job? = null
    private var activeHeartbeatJob: Job? = null

    @Volatile
    private var localCancelReason: String? = null

    private var activeConnection: SyncConnection? = null
    private var activeChannel: SyncSecureChannel? = null
    private var activeHandshake: SyncHandshakeMaterial? = null

    private var localPairingGate: CompletableDeferred<Unit>? = null
    private var peerPairingGate: CompletableDeferred<Unit>? = null
    private var localCommitGate: CompletableDeferred<String>? = null
    private var peerCommitGate: CompletableDeferred<String>? = null
    private var conflictResolutionDoneGate: CompletableDeferred<SyncMergePlan>? = null

    // Active session context for conflict resolution
    private var activeInitiatorSnapshot: SyncSnapshot? = null
    private var activeResponderSnapshot: SyncSnapshot? = null
    private var activeAnalysis: SyncDiffAnalysis? = null
    private var activeResolutions: MutableMap<String, SyncResolution> = linkedMapOf()
    private var activeInitiatorName: String = ""
    private var activeResponderName: String = ""

    fun toggleCategory(category: SyncCategory) {
        val current = _selectedCategories.value
        val updated = if (category in current) {
            if (current.size <= 1) current else current - category
        } else {
            current + category
        }
        _selectedCategories.value = updated
        val s = _state.value
        if (s is SyncSessionState.Discovering) {
            _state.value = s.copy(selectedCategories = updated)
        }
    }

    fun startDiscovery() {
        localCancelReason = null
        stopAllInternal()
        sessionJob = scope.launch {
            try {
                val identity = metadataStore.getOrCreateIdentity()
                val startedServer = transportFactory.startServer()
                server = startedServer
                val ips = transportFactory.getLocalIpAddresses()
                _state.value = SyncSessionState.Discovering(
                    localIdentity = identity,
                    localAddresses = ips,
                    serverPort = startedServer.port,
                    discoveredDevices = emptyList(),
                    selectedCategories = _selectedCategories.value
                )

                discoveryJob = scope.launch {
                    discoveryService.discoverAndAdvertise(identity, startedServer.port)
                        .collect { devices ->
                            val current = _state.value
                            if (current is SyncSessionState.Discovering) {
                                _state.value = current.copy(discoveredDevices = devices)
                            }
                        }
                }

                acceptJob = scope.launch {
                    try {
                        val incoming = startedServer.accept()
                        discoveryJob?.cancel()
                        discoveryJob = null
                        runCatching { server?.close() }
                        server = null
                        acceptJob = null
                        sessionJob = scope.launch {
                            runSession(
                                connection = incoming,
                                isInitiator = false,
                                localIdentity = identity
                            )
                        }
                    } catch (_: CancellationException) {
                        // Expected when user initiates outgoing connection or closes screen
                    } catch (t: Throwable) {
                        if (_state.value is SyncSessionState.Discovering) {
                            _state.value = SyncSessionState.Failed(
                                message = t.message ?: "Error al aceptar conexión entrante"
                            )
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t !is CancellationException) {
                    _state.value = SyncSessionState.Failed(
                        message = t.message ?: "No se pudo iniciar el servicio de sincronización"
                    )
                }
            }
        }
    }

    fun connectToDevice(device: DiscoveredSyncDevice) {
        connectManual(device.hostAddress, device.port, device.deviceName)
    }

    fun connectManual(host: String, port: Int, targetLabel: String = "$host:$port") {
        val trimmedHost = host.trim()
        if (trimmedHost.isEmpty() || port !in 1..65535) {
            _state.value = SyncSessionState.Failed("Dirección IP o puerto inválido")
            return
        }
        localCancelReason = null
        stopDiscoveryOnly()
        sessionJob?.cancel()
        sessionJob = scope.launch {
            try {
                val identity = metadataStore.getOrCreateIdentity()
                _state.value = SyncSessionState.Connecting(
                    targetName = targetLabel,
                    isInitiator = true
                )
                val conn = transportFactory.connect(trimmedHost, port)
                runSession(
                    connection = conn,
                    isInitiator = true,
                    localIdentity = identity
                )
            } catch (_: CancellationException) {
                // Cancelled cleanly
            } catch (t: Throwable) {
                _state.value = SyncSessionState.Failed(
                    message = "No se pudo conectar con $targetLabel: ${t.message ?: "sin respuesta"}"
                )
                cleanupActiveSession()
            }
        }
    }

    fun markBiometricVerified() {
        val current = _state.value
        if (current is SyncSessionState.AwaitingPairingConfirm && !current.biometricVerified) {
            _state.value = current.copy(biometricVerified = true)
        }
    }

    fun confirmPairing() {
        val current = _state.value
        if (current !is SyncSessionState.AwaitingPairingConfirm) return
        if (current.biometricRequired && !current.biometricVerified) return
        if (current.localConfirmed) return

        _state.value = current.copy(localConfirmed = true)
        localPairingGate?.complete(Unit)
    }

    fun updateResolution(resolution: SyncResolution) {
        val current = _state.value
        if (current !is SyncSessionState.ResolvingConflicts || !current.isInitiator) return
        activeResolutions[resolution.conflictId] = resolution
        val updatedMap = activeResolutions.toMap()
        _state.value = current.copy(resolutions = updatedMap)

        scope.launch {
            if (_state.value !is SyncSessionState.ResolvingConflicts) return@launch
            runCatching {
                sendEncrypted(
                    SyncWireMessage.ResolutionPreview(
                        initiatorDeviceName = current.initiatorDeviceName,
                        responderDeviceName = current.responderDeviceName,
                        conflicts = current.conflicts,
                        resolutions = updatedMap,
                        autoChangesCount = current.autoChangesCount
                    )
                )
            }
        }
    }

    fun applyQuickSideForHostConflict(conflictId: String, side: SyncSide) {
        val current = _state.value
        if (current !is SyncSessionState.ResolvingConflicts || !current.isInitiator) return
        val conflict = current.conflicts.firstOrNull { it.conflictId == conflictId }
            as? SyncConflict.HostMatchConflict ?: return
        val resolution = SyncResolution.HostMatchResolution(
            conflictId = conflictId,
            nameChoice = if (side == SyncSide.INITIATOR) NameChoiceMode.USE_INITIATOR else NameChoiceMode.USE_RESPONDER,
            fieldChoices = conflict.differingFields.associateWith { side },
            altAddressesMode = if (side == SyncSide.INITIATOR) {
                AltAddressesMergeMode.USE_INITIATOR
            } else {
                AltAddressesMergeMode.USE_RESPONDER
            }
        )
        updateResolution(resolution)
    }

    fun applyQuickSideForAllSettings(side: SyncSide) {
        val current = _state.value
        if (current !is SyncSessionState.ResolvingConflicts || !current.isInitiator) return
        val conflict = current.conflicts.firstOrNull { it is SyncConflict.SettingsConflict }
            as? SyncConflict.SettingsConflict ?: return
        val resolution = SyncResolution.SettingsResolution(
            conflictId = conflict.conflictId,
            fieldChoices = conflict.diffs.associate { it.key to side }
        )
        updateResolution(resolution)
    }

    fun proceedToCommitConfirmation() {
        val current = _state.value
        if (current !is SyncSessionState.ResolvingConflicts || !current.isInitiator) return
        val initSnap = activeInitiatorSnapshot ?: return
        val respSnap = activeResponderSnapshot ?: return
        val analysis = activeAnalysis ?: return

        val plan = diffEngine.buildMergePlan(
            initiator = initSnap,
            responder = respSnap,
            analysis = analysis,
            resolutions = activeResolutions.toMap()
        )
        conflictResolutionDoneGate?.complete(plan)
    }

    fun confirmCommit() {
        val current = _state.value
        if (current !is SyncSessionState.AwaitingDualCommitConfirm) return
        if (current.localConfirmed) return

        _state.value = current.copy(localConfirmed = true)
        localCommitGate?.complete(current.plan.planHash)
    }

    fun cancelSession(reason: String = "Sincronización cancelada por el usuario") {
        localCancelReason = reason
        scope.launch {
            runCatching {
                if (activeChannel != null && activeConnection != null) {
                    sendEncrypted(SyncWireMessage.Abort(reason))
                }
            }
            val runningSession = sessionJob
            stopAllInternal()
            runningSession?.join()
            _state.value = SyncSessionState.Failed(message = reason, wasCancelled = true)
        }
    }

    fun resetToIdle() {
        localCancelReason = null
        stopAllInternal()
        _state.value = SyncSessionState.Idle
    }

    private suspend fun runSession(
        connection: SyncConnection,
        isInitiator: Boolean,
        localIdentity: SyncDeviceIdentity
    ) {
        activeConnection = connection
        val ephKeyPair = SyncEphemeralKeyPair.generate()
        val localNonce = SyncCrypto.generateNonce()
        var heartbeatJob: Job? = null
        var readerJob: Job? = null

        try {
            // 1. Plaintext X25519 + nonce handshake
            val peerDeviceId: String
            val peerDeviceName: String
            val effectiveCategories: Set<SyncCategory>
            val handshakeMaterial: SyncHandshakeMaterial

            if (isInitiator) {
                val hello = SyncWireMessage.Hello(
                    protocolVersion = SyncProtocol.PROTOCOL_VERSION,
                    deviceId = localIdentity.deviceId,
                    deviceName = localIdentity.deviceName,
                    ephemeralPublicKeyB64 = SyncCrypto.toBase64(ephKeyPair.publicKeyBytes),
                    nonceB64 = SyncCrypto.toBase64(localNonce),
                    categories = _selectedCategories.value
                )
                sendPlaintext(connection, hello)

                val ack = receivePlaintext(connection) as? SyncWireMessage.HelloAck
                    ?: throw IllegalStateException("Respuesta de emparejamiento inválida")
                if (ack.protocolVersion != SyncProtocol.PROTOCOL_VERSION) {
                    throw IllegalStateException("Versión de protocolo incompatible (v${ack.protocolVersion})")
                }
                peerDeviceId = ack.deviceId
                peerDeviceName = ack.deviceName
                effectiveCategories = ack.acceptedCategories
                val peerPub = SyncCrypto.fromBase64(ack.ephemeralPublicKeyB64)
                val peerNonce = SyncCrypto.fromBase64(ack.nonceB64)
                val shared = ephKeyPair.computeSharedSecret(peerPub)
                handshakeMaterial = try {
                    SyncCrypto.deriveHandshakeMaterial(
                        sharedSecret = shared,
                        initiatorDeviceId = localIdentity.deviceId,
                        responderDeviceId = peerDeviceId,
                        initiatorPublicKey = ephKeyPair.publicKeyBytes,
                        responderPublicKey = peerPub,
                        initiatorNonce = localNonce,
                        responderNonce = peerNonce
                    )
                } finally {
                    shared.fill(0)
                }
            } else {
                val hello = receivePlaintext(connection) as? SyncWireMessage.Hello
                    ?: throw IllegalStateException("Solicitud de emparejamiento inválida")
                if (hello.protocolVersion != SyncProtocol.PROTOCOL_VERSION) {
                    throw IllegalStateException("Versión de protocolo incompatible (v${hello.protocolVersion})")
                }
                peerDeviceId = hello.deviceId
                peerDeviceName = hello.deviceName
                effectiveCategories = hello.categories.ifEmpty { SyncCategory.entries.toSet() }
                val ack = SyncWireMessage.HelloAck(
                    protocolVersion = SyncProtocol.PROTOCOL_VERSION,
                    deviceId = localIdentity.deviceId,
                    deviceName = localIdentity.deviceName,
                    ephemeralPublicKeyB64 = SyncCrypto.toBase64(ephKeyPair.publicKeyBytes),
                    nonceB64 = SyncCrypto.toBase64(localNonce),
                    acceptedCategories = effectiveCategories
                )
                sendPlaintext(connection, ack)

                val peerPub = SyncCrypto.fromBase64(hello.ephemeralPublicKeyB64)
                val peerNonce = SyncCrypto.fromBase64(hello.nonceB64)
                val shared = ephKeyPair.computeSharedSecret(peerPub)
                handshakeMaterial = try {
                    SyncCrypto.deriveHandshakeMaterial(
                        sharedSecret = shared,
                        initiatorDeviceId = peerDeviceId,
                        responderDeviceId = localIdentity.deviceId,
                        initiatorPublicKey = peerPub,
                        responderPublicKey = ephKeyPair.publicKeyBytes,
                        initiatorNonce = peerNonce,
                        responderNonce = localNonce
                    )
                } finally {
                    shared.fill(0)
                }
            }

            ephKeyPair.clear()
            activeHandshake = handshakeMaterial
            val channel = handshakeMaterial.openChannel(isInitiator)
            activeChannel = channel

            val localSettings = settingsRepository.getSettings()
            val needsBiometric = localSettings.requireBiometricForCredentials &&
                (SyncCategory.PASSWORDS in effectiveCategories || SyncCategory.SSH_KEYS in effectiveCategories)

            localPairingGate = CompletableDeferred()
            peerPairingGate = CompletableDeferred()
            localCommitGate = CompletableDeferred()
            peerCommitGate = CompletableDeferred()
            val peerSnapshotDeferred = CompletableDeferred<SyncWireMessage.SnapshotTransfer>()
            val peerPlanDeferred = CompletableDeferred<SyncMergePlan>()
            val peerCommitDoneDeferred = CompletableDeferred<SyncWireMessage.CommitDone>()

            // Start heartbeat loop
            heartbeatJob = scope.launch {
                while (isActive) {
                    delay(HEARTBEAT_INTERVAL_MS)
                    runCatching {
                        sendEncrypted(SyncWireMessage.Heartbeat(System.currentTimeMillis()))
                    }.onFailure { break }
                }
            }
            activeHeartbeatJob = heartbeatJob

            // Start encrypted reader loop before exposing AwaitingPairingConfirm
            readerJob = scope.launch {
                try {
                    while (isActive) {
                        val msg = receiveEncrypted(connection, channel)
                        when (msg) {
                            is SyncWireMessage.Heartbeat -> Unit

                            is SyncWireMessage.Abort -> {
                                throw RemoteAbortException(msg.reason)
                            }

                            is SyncWireMessage.SasConfirm -> {
                                val received = SyncCrypto.fromBase64(msg.verifyTokenB64)
                                val expected = handshakeMaterial.expectedPeerVerifyToken(isInitiator)
                                val valid = try {
                                    SyncCrypto.constantTimeEquals(received, expected)
                                } finally {
                                    received.fill(0)
                                    expected.fill(0)
                                }
                                if (!valid) {
                                    throw SecurityException("Falló la verificación criptográfica del código SAS")
                                }
                                val cur = _state.value
                                if (cur is SyncSessionState.AwaitingPairingConfirm) {
                                    _state.value = cur.copy(peerConfirmed = true)
                                }
                                peerPairingGate?.complete(Unit)
                            }

                            is SyncWireMessage.SnapshotTransfer -> {
                                peerSnapshotDeferred.complete(msg)
                            }

                            is SyncWireMessage.ResolutionPreview -> {
                                if (!isInitiator && !peerPlanDeferred.isCompleted) {
                                    _state.value = SyncSessionState.ResolvingConflicts(
                                        isInitiator = false,
                                        initiatorDeviceName = msg.initiatorDeviceName,
                                        responderDeviceName = msg.responderDeviceName,
                                        peerDeviceName = peerDeviceName,
                                        conflicts = msg.conflicts,
                                        resolutions = msg.resolutions,
                                        autoChangesCount = msg.autoChangesCount
                                    )
                                }
                            }

                            is SyncWireMessage.PlanProposal -> {
                                if (!diffEngine.verifyPlanHash(msg.plan)) {
                                    throw SecurityException("Integridad del plan de sincronización inválida")
                                }
                                peerPlanDeferred.complete(msg.plan)
                            }

                            is SyncWireMessage.CommitApprove -> {
                                val cur = _state.value
                                if (cur is SyncSessionState.AwaitingDualCommitConfirm) {
                                    _state.value = cur.copy(peerConfirmed = true)
                                }
                                peerCommitGate?.complete(msg.planHash)
                            }

                            is SyncWireMessage.CommitDone -> {
                                peerCommitDoneDeferred.complete(msg)
                            }

                            is SyncWireMessage.Hello, is SyncWireMessage.HelloAck -> {
                                throw IllegalStateException("Mensaje de handshake inesperado tras abrir canal cifrado")
                            }
                        }
                    }
                } catch (t: Throwable) {
                    localPairingGate?.completeExceptionally(t)
                    peerPairingGate?.completeExceptionally(t)
                    conflictResolutionDoneGate?.completeExceptionally(t)
                    peerSnapshotDeferred.completeExceptionally(t)
                    peerPlanDeferred.completeExceptionally(t)
                    localCommitGate?.completeExceptionally(t)
                    peerCommitGate?.completeExceptionally(t)
                    peerCommitDoneDeferred.completeExceptionally(t)
                }
            }
            activeReaderJob = readerJob

            _state.value = SyncSessionState.AwaitingPairingConfirm(
                isInitiator = isInitiator,
                localDeviceName = localIdentity.deviceName,
                peerDeviceId = peerDeviceId,
                peerDeviceName = peerDeviceName,
                sasCode = handshakeMaterial.sasCode,
                categories = effectiveCategories,
                localConfirmed = false,
                peerConfirmed = false,
                biometricRequired = needsBiometric,
                biometricVerified = !needsBiometric
            )

            // 2. Wait for local SAS confirmation, send token, then wait for peer SAS confirmation
            localPairingGate!!.await()
            val localToken = handshakeMaterial.localVerifyToken(isInitiator)
            try {
                sendEncrypted(SyncWireMessage.SasConfirm(SyncCrypto.toBase64(localToken)))
            } finally {
                localToken.fill(0)
            }
            peerPairingGate!!.await()

            // 3. Exchange encrypted snapshots
            _state.value = SyncSessionState.ExchangingSnapshots(peerDeviceName)
            val localSnapshot = snapshotProvider.buildSnapshot(localIdentity, effectiveCategories)
            val localPeerRecord = metadataStore.getPeer(peerDeviceId)
            sendEncrypted(
                SyncWireMessage.SnapshotTransfer(
                    snapshot = localSnapshot,
                    lastKnownPeerSyncAt = localPeerRecord?.lastSyncAt
                )
            )
            val peerTransfer = peerSnapshotDeferred.await()
            val peerSnapshot = peerTransfer.snapshot

            // Only trust tombstones when BOTH devices remember syncing with each other previously
            val effectiveLastSyncAt = if (localPeerRecord != null && peerTransfer.lastKnownPeerSyncAt != null) {
                minOf(localPeerRecord.lastSyncAt, peerTransfer.lastKnownPeerSyncAt)
            } else {
                null
            }

            // 4. Diff & conflict resolution (Initiator drives, Responder mirrors live)
            val proposedPlan: SyncMergePlan = if (isInitiator) {
                val analysis = diffEngine.analyze(
                    initiator = localSnapshot,
                    responder = peerSnapshot,
                    lastSyncAt = effectiveLastSyncAt
                )
                activeInitiatorSnapshot = localSnapshot
                activeResponderSnapshot = peerSnapshot
                activeAnalysis = analysis
                activeResolutions = analysis.defaultResolutions.toMutableMap()
                activeInitiatorName = localIdentity.deviceName
                activeResponderName = peerDeviceName

                val plan = if (analysis.conflicts.isEmpty()) {
                    diffEngine.buildMergePlan(
                        initiator = localSnapshot,
                        responder = peerSnapshot,
                        analysis = analysis,
                        resolutions = emptyMap()
                    )
                } else {
                    conflictResolutionDoneGate = CompletableDeferred()
                    _state.value = SyncSessionState.ResolvingConflicts(
                        isInitiator = true,
                        initiatorDeviceName = localIdentity.deviceName,
                        responderDeviceName = peerDeviceName,
                        peerDeviceName = peerDeviceName,
                        conflicts = analysis.conflicts,
                        resolutions = activeResolutions.toMap(),
                        autoChangesCount = analysis.autoChangesCount
                    )
                    sendEncrypted(
                        SyncWireMessage.ResolutionPreview(
                            initiatorDeviceName = localIdentity.deviceName,
                            responderDeviceName = peerDeviceName,
                            conflicts = analysis.conflicts,
                            resolutions = activeResolutions.toMap(),
                            autoChangesCount = analysis.autoChangesCount
                        )
                    )
                    conflictResolutionDoneGate!!.await()
                }
                sendEncrypted(SyncWireMessage.PlanProposal(plan))
                plan
            } else {
                peerPlanDeferred.await()
            }

            // 5. Dual commit confirmation on BOTH devices over exact planHash
            val peerAlreadyApproved = peerCommitGate?.isCompleted == true
            _state.value = SyncSessionState.AwaitingDualCommitConfirm(
                isInitiator = isInitiator,
                peerDeviceName = peerDeviceName,
                plan = proposedPlan,
                localConfirmed = false,
                peerConfirmed = peerAlreadyApproved,
                canReturnToConflicts = false
            )

            val localApprovedHash = localCommitGate!!.await()
            sendEncrypted(SyncWireMessage.CommitApprove(localApprovedHash))
            val peerApprovedHash = peerCommitGate!!.await()

            if (!SyncCrypto.constantTimeEquals(localApprovedHash, peerApprovedHash) ||
                !SyncCrypto.constantTimeEquals(localApprovedHash, proposedPlan.planHash)
            ) {
                throw SecurityException("El hash del plan aprobado no coincide entre ambos dispositivos")
            }

            // 6. Atomic local commit on both devices
            _state.value = SyncSessionState.Applying(peerDeviceName)
            val applyResult = try {
                val res = planApplier.applyPlan(
                    plan = proposedPlan,
                    peerDeviceId = peerDeviceId,
                    peerDeviceName = peerDeviceName
                )
                sendEncrypted(SyncWireMessage.CommitDone(success = true))
                res
            } catch (t: Throwable) {
                runCatching {
                    sendEncrypted(SyncWireMessage.CommitDone(success = false, errorMessage = t.message))
                }
                throw t
            }

            // Wait briefly for peer's CommitDone confirmation
            val peerDone = runCatching { peerCommitDoneDeferred.await() }.getOrNull()
            readerJob?.cancel()
            heartbeatJob?.cancel()

            if (peerDone != null && !peerDone.success) {
                _state.value = SyncSessionState.Failed(
                    message = "El otro dispositivo no pudo aplicar los cambios: ${peerDone.errorMessage ?: "error interno"}"
                )
            } else {
                _state.value = SyncSessionState.Completed(
                    peerDeviceName = peerDeviceName,
                    plan = proposedPlan,
                    biometricSettingAdjusted = applyResult.biometricSettingAdjusted
                )
            }
        } catch (abort: RemoteAbortException) {
            _state.value = SyncSessionState.Failed(
                message = abort.message ?: "El otro dispositivo canceló la sincronización",
                wasCancelled = true
            )
        } catch (_: CancellationException) {
            // Cancelled cleanly by caller
        } catch (t: Throwable) {
            if (localCancelReason == null) {
                runCatching {
                    if (activeChannel != null && activeConnection != null) {
                        sendEncrypted(SyncWireMessage.Abort(t.message ?: "Error de sincronización"))
                    }
                }
                _state.value = SyncSessionState.Failed(
                    message = t.message ?: "Error durante la sincronización"
                )
            }
        } finally {
            ephKeyPair.clear()
            readerJob?.cancel()
            heartbeatJob?.cancel()
            cleanupActiveSession()
        }
    }

    private suspend fun sendPlaintext(connection: SyncConnection, message: SyncWireMessage) {
        val bytes = SyncProtocol.json.encodeToString(message).toByteArray(StandardCharsets.UTF_8)
        connection.sendPlaintextFrame(bytes)
    }

    private suspend fun receivePlaintext(connection: SyncConnection): SyncWireMessage {
        val bytes = connection.receivePlaintextFrame()
        return SyncProtocol.json.decodeFromString(String(bytes, StandardCharsets.UTF_8))
    }

    private suspend fun sendEncrypted(message: SyncWireMessage) {
        val conn = activeConnection ?: throw IllegalStateException("Sin conexión activa")
        val chan = activeChannel ?: throw IllegalStateException("Canal cifrado no inicializado")
        val plainBytes = SyncProtocol.json.encodeToString(message).toByteArray(StandardCharsets.UTF_8)
        val encrypted = try {
            chan.encrypt(plainBytes)
        } finally {
            plainBytes.fill(0)
        }
        conn.sendEncryptedFrame(encrypted)
    }

    private suspend fun receiveEncrypted(
        connection: SyncConnection,
        channel: SyncSecureChannel
    ): SyncWireMessage {
        val encrypted = connection.receiveEncryptedFrame()
        val plainBytes = channel.decrypt(encrypted)
        return try {
            SyncProtocol.json.decodeFromString(String(plainBytes, StandardCharsets.UTF_8))
        } finally {
            plainBytes.fill(0)
        }
    }

    private fun stopDiscoveryOnly() {
        discoveryJob?.cancel()
        discoveryJob = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { server?.close() }
        server = null
    }

    private fun cleanupActiveSession() {
        activeChannel?.close()
        activeChannel = null
        activeHandshake?.clear()
        activeHandshake = null
        runCatching { activeConnection?.close() }
        activeConnection = null
        activeInitiatorSnapshot = null
        activeResponderSnapshot = null
        activeAnalysis = null
        activeResolutions.clear()
        localPairingGate = null
        peerPairingGate = null
        localCommitGate = null
        peerCommitGate = null
        conflictResolutionDoneGate = null
    }

    private fun stopAllInternal() {
        stopDiscoveryOnly()
        activeReaderJob?.cancel()
        activeReaderJob = null
        activeHeartbeatJob?.cancel()
        activeHeartbeatJob = null
        sessionJob?.cancel()
        sessionJob = null
        cleanupActiveSession()
    }

    private class RemoteAbortException(message: String) : Exception(message)

    companion object {
        private const val HEARTBEAT_INTERVAL_MS = 8_000L
    }
}
