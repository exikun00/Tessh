package com.exikun00.tessh.domain.sync

import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.data.sync.SyncApplyResult
import com.exikun00.tessh.data.sync.SyncMetadataStore
import com.exikun00.tessh.data.sync.SyncPlanApplier
import com.exikun00.tessh.data.sync.SyncSnapshotProvider
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.usecase.FakeSettingsRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.charset.StandardCharsets

class SyncSessionCoordinatorTest {

    @Test
    fun `full two-device bidirectional sync resolves password conflict with dual confirmation`() = runBlocking {
        val bus = InMemoryTransportBus()
        val snapA = SyncSnapshot(
            deviceId = "dev-a",
            deviceName = "Pixel",
            capturedAt = 1_000L,
            categories = SyncCategory.entries.toSet(),
            hosts = listOf(
                SyncHostRecord(
                    id = "host-1",
                    name = "Proxmox",
                    primaryIp = "192.168.1.10",
                    hostType = HostType.PROXMOX_VE,
                    authType = AuthType.PASSWORD,
                    passwordBase64 = SyncCrypto.toBase64("pwd-A".toByteArray(StandardCharsets.UTF_8))
                )
            )
        )
        val snapB = SyncSnapshot(
            deviceId = "dev-b",
            deviceName = "Tablet",
            capturedAt = 1_000L,
            categories = SyncCategory.entries.toSet(),
            hosts = listOf(
                SyncHostRecord(
                    id = "host-1",
                    name = "Proxmox",
                    primaryIp = "192.168.1.10",
                    hostType = HostType.PROXMOX_VE,
                    authType = AuthType.PASSWORD,
                    passwordBase64 = SyncCrypto.toBase64("pwd-B".toByteArray(StandardCharsets.UTF_8))
                )
            )
        )

        var appliedOnA: SyncMergePlan? = null
        var appliedOnB: SyncMergePlan? = null

        val coordA = SyncSessionCoordinator(
            transportFactory = bus.factoryFor("A"),
            discoveryService = EmptyDiscoveryService,
            metadataStore = InMemoryMetadataStore(SyncDeviceIdentity("dev-a", "Pixel")),
            snapshotProvider = object : SyncSnapshotProvider {
                override suspend fun buildSnapshot(identity: SyncDeviceIdentity, categories: Set<SyncCategory>) = snapA
            },
            diffEngine = SyncDiffEngine(),
            planApplier = object : SyncPlanApplier {
                override suspend fun applyPlan(plan: SyncMergePlan, peerDeviceId: String, peerDeviceName: String): SyncApplyResult {
                    appliedOnA = plan
                    return SyncApplyResult(2_000L, false)
                }
            },
            settingsRepository = FakeSettingsRepository(AppSettings())
        )
        val coordB = SyncSessionCoordinator(
            transportFactory = bus.factoryFor("B"),
            discoveryService = EmptyDiscoveryService,
            metadataStore = InMemoryMetadataStore(SyncDeviceIdentity("dev-b", "Tablet")),
            snapshotProvider = object : SyncSnapshotProvider {
                override suspend fun buildSnapshot(identity: SyncDeviceIdentity, categories: Set<SyncCategory>) = snapB
            },
            diffEngine = SyncDiffEngine(),
            planApplier = object : SyncPlanApplier {
                override suspend fun applyPlan(plan: SyncMergePlan, peerDeviceId: String, peerDeviceName: String): SyncApplyResult {
                    appliedOnB = plan
                    return SyncApplyResult(2_000L, false)
                }
            },
            settingsRepository = FakeSettingsRepository(AppSettings())
        )

        withTimeout(10_000L) {
            // Responder B starts listening
            coordB.startDiscovery()
            val discB = coordB.state.first { it is SyncSessionState.Discovering } as SyncSessionState.Discovering

            // Initiator A connects to B
            coordA.connectManual("127.0.0.1", discB.serverPort, "Tablet")

            // Both reach AwaitingPairingConfirm with identical 6-digit SAS code
            val pairA = coordA.state.first { it is SyncSessionState.AwaitingPairingConfirm } as SyncSessionState.AwaitingPairingConfirm
            val pairB = coordB.state.first { it is SyncSessionState.AwaitingPairingConfirm } as SyncSessionState.AwaitingPairingConfirm
            assertEquals(pairA.sasCode, pairB.sasCode)

            // Both confirm SAS
            coordA.confirmPairing()
            coordB.confirmPairing()

            // Initiator resolves conflict, Responder receives live mirror
            val resA = coordA.state.first { it is SyncSessionState.ResolvingConflicts } as SyncSessionState.ResolvingConflicts
            val resB = coordB.state.first { it is SyncSessionState.ResolvingConflicts } as SyncSessionState.ResolvingConflicts
            assertTrue(resA.isInitiator)
            assertTrue(!resB.isInitiator)
            assertEquals(1, resA.conflicts.size)

            val conflict = resA.conflicts.single()
            coordA.applyQuickSideForHostConflict(conflict.conflictId, SyncSide.RESPONDER)
            coordA.proceedToCommitConfirmation()

            // Both reach AwaitingDualCommitConfirm with identical planHash
            val confirmA = coordA.state.first { it is SyncSessionState.AwaitingDualCommitConfirm } as SyncSessionState.AwaitingDualCommitConfirm
            val confirmB = coordB.state.first { it is SyncSessionState.AwaitingDualCommitConfirm } as SyncSessionState.AwaitingDualCommitConfirm
            assertEquals(confirmA.plan.planHash, confirmB.plan.planHash)

            // Both confirm final commit
            coordA.confirmCommit()
            coordB.confirmCommit()

            // Both finish Completed
            val doneA = coordA.state.first { it is SyncSessionState.Completed } as SyncSessionState.Completed
            val doneB = coordB.state.first { it is SyncSessionState.Completed } as SyncSessionState.Completed
            assertEquals(doneA.plan.planHash, doneB.plan.planHash)
            assertEquals(
                SyncCrypto.toBase64("pwd-B".toByteArray(StandardCharsets.UTF_8)),
                appliedOnA?.hostsToUpsert?.single()?.passwordBase64
            )
            assertEquals(appliedOnA?.planHash, appliedOnB?.planHash)
        }

        coordA.resetToIdle()
        coordB.resetToIdle()
    }

    @Test
    fun `cancelling during pairing aborts both devices without applying any changes`() = runBlocking {
        val bus = InMemoryTransportBus()
        var appliedA = false
        var appliedB = false

        val coordA = SyncSessionCoordinator(
            transportFactory = bus.factoryFor("A"),
            discoveryService = EmptyDiscoveryService,
            metadataStore = InMemoryMetadataStore(SyncDeviceIdentity("dev-a", "Pixel")),
            snapshotProvider = object : SyncSnapshotProvider {
                override suspend fun buildSnapshot(identity: SyncDeviceIdentity, categories: Set<SyncCategory>) =
                    SyncSnapshot(identity.deviceId, identity.deviceName, 1_000L, categories)
            },
            diffEngine = SyncDiffEngine(),
            planApplier = object : SyncPlanApplier {
                override suspend fun applyPlan(plan: SyncMergePlan, peerDeviceId: String, peerDeviceName: String): SyncApplyResult {
                    appliedA = true
                    return SyncApplyResult(1L, false)
                }
            },
            settingsRepository = FakeSettingsRepository(AppSettings())
        )
        val coordB = SyncSessionCoordinator(
            transportFactory = bus.factoryFor("B"),
            discoveryService = EmptyDiscoveryService,
            metadataStore = InMemoryMetadataStore(SyncDeviceIdentity("dev-b", "Tablet")),
            snapshotProvider = object : SyncSnapshotProvider {
                override suspend fun buildSnapshot(identity: SyncDeviceIdentity, categories: Set<SyncCategory>) =
                    SyncSnapshot(identity.deviceId, identity.deviceName, 1_000L, categories)
            },
            diffEngine = SyncDiffEngine(),
            planApplier = object : SyncPlanApplier {
                override suspend fun applyPlan(plan: SyncMergePlan, peerDeviceId: String, peerDeviceName: String): SyncApplyResult {
                    appliedB = true
                    return SyncApplyResult(1L, false)
                }
            },
            settingsRepository = FakeSettingsRepository(AppSettings())
        )

        withTimeout(10_000L) {
            coordB.startDiscovery()
            val discB = coordB.state.first { it is SyncSessionState.Discovering } as SyncSessionState.Discovering
            coordA.connectManual("127.0.0.1", discB.serverPort, "Tablet")

            coordA.state.first { it is SyncSessionState.AwaitingPairingConfirm }
            coordB.state.first { it is SyncSessionState.AwaitingPairingConfirm }

            coordB.cancelSession("Rechazado en Tablet")

            val failA = coordA.state.first { it is SyncSessionState.Failed } as SyncSessionState.Failed
            val failB = coordB.state.first { it is SyncSessionState.Failed } as SyncSessionState.Failed
            assertTrue(failA.wasCancelled)
            assertTrue(failB.wasCancelled)
            assertTrue(!appliedA && !appliedB)
        }

        coordA.resetToIdle()
        coordB.resetToIdle()
    }

    private object EmptyDiscoveryService : SyncDiscoveryService {
        override fun discoverAndAdvertise(identity: SyncDeviceIdentity, serverPort: Int): Flow<List<DiscoveredSyncDevice>> =
            emptyFlow()
    }

    private class InMemoryMetadataStore(initial: SyncDeviceIdentity) : SyncMetadataStore {
        private val idFlow = MutableStateFlow(initial)
        private val peersFlow = MutableStateFlow<List<SyncPeerSummary>>(emptyList())
        override fun observeIdentity(): Flow<SyncDeviceIdentity> = idFlow
        override suspend fun getOrCreateIdentity(): SyncDeviceIdentity = idFlow.value
        override suspend fun setDeviceName(name: String) { idFlow.value = idFlow.value.copy(deviceName = name) }
        override fun observePeers(): Flow<List<SyncPeerSummary>> = peersFlow
        override suspend fun getPeer(peerDeviceId: String): SyncPeerSummary? =
            peersFlow.value.firstOrNull { it.peerDeviceId == peerDeviceId }
        override suspend fun recordPeerSync(peer: SyncPeerSummary) {
            peersFlow.value = peersFlow.value.filterNot { it.peerDeviceId == peer.peerDeviceId } + peer
        }
    }

    private class InMemoryTransportBus {
        private var nextPort = 40000
        private val servers = mutableMapOf<Int, Channel<SyncConnection>>()

        fun factoryFor(label: String): SyncTransportFactory = object : SyncTransportFactory {
            override suspend fun startServer(): SyncServer {
                val port = nextPort++
                val incoming = Channel<SyncConnection>(Channel.UNLIMITED)
                servers[port] = incoming
                return object : SyncServer {
                    override val port: Int = port
                    override suspend fun accept(): SyncConnection = incoming.receive()
                    override fun close() {
                        servers.remove(port)
                        incoming.close()
                    }
                }
            }

            override suspend fun connect(host: String, port: Int, timeoutMs: Int): SyncConnection {
                val serverChan = servers[port] ?: throw IOException("No server on $port")
                val aToB = Channel<Pair<Boolean, ByteArray>>(Channel.UNLIMITED)
                val bToA = Channel<Pair<Boolean, ByteArray>>(Channel.UNLIMITED)
                val clientConn = ChannelSyncConnection(aToB, bToA)
                val serverConn = ChannelSyncConnection(bToA, aToB)
                serverChan.send(serverConn)
                return clientConn
            }

            override fun getLocalIpAddresses(): List<String> = listOf("127.0.0.1")
        }
    }

    private class ChannelSyncConnection(
        private val tx: Channel<Pair<Boolean, ByteArray>>,
        private val rx: Channel<Pair<Boolean, ByteArray>>
    ) : SyncConnection {
        override val remoteAddress: String = "127.0.0.1"
        override suspend fun sendPlaintextFrame(payload: ByteArray) { tx.send(false to payload.copyOf()) }
        override suspend fun receivePlaintextFrame(): ByteArray {
            val (enc, data) = rx.receive()
            if (enc) throw IOException("Expected plaintext")
            return data
        }
        override suspend fun sendEncryptedFrame(payload: ByteArray) { tx.send(true to payload.copyOf()) }
        override suspend fun receiveEncryptedFrame(): ByteArray {
            val (enc, data) = rx.receive()
            if (!enc) throw IOException("Expected encrypted")
            return data
        }
        override fun close() {
            tx.close()
            rx.close()
        }
    }
}
