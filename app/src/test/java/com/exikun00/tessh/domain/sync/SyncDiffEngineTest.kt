package com.exikun00.tessh.domain.sync

import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class SyncDiffEngineTest {

    private val engine = SyncDiffEngine()

    private fun b64(text: String): String =
        SyncCrypto.toBase64(text.toByteArray(StandardCharsets.UTF_8))

    private fun baseHost(
        id: String,
        name: String,
        ip: String = "192.168.1.10",
        port: Int = 22,
        user: String = "root",
        hostType: HostType = HostType.PHYSICAL_SERVER,
        parentHostOrMac: String = "",
        authType: AuthType = AuthType.PASSWORD,
        authKeyId: String? = null,
        password: String? = "pass-a",
        createdAt: Long = 100L,
        updatedAt: Long = 200L,
        passwordUpdatedAt: Long = 200L
    ): SyncHostRecord = SyncHostRecord(
        id = id,
        name = name,
        primaryIp = ip,
        sshPort = port,
        sshUser = user,
        hostType = hostType,
        parentHostOrMac = parentHostOrMac,
        authType = authType,
        authKeyId = authKeyId,
        createdAt = createdAt,
        updatedAt = updatedAt,
        passwordUpdatedAt = passwordUpdatedAt,
        passwordBase64 = password?.let(::b64)
    )

    @Test
    fun `same IP and user with different UUID and password creates HostMatchConflict and unifies UUID`() {
        val initSnap = SyncSnapshot(
            deviceId = "A",
            deviceName = "Pixel",
            capturedAt = 1_000L,
            categories = setOf(SyncCategory.HOSTS, SyncCategory.PASSWORDS),
            hosts = listOf(
                baseHost(id = "uuid-a", name = "Proxmox", password = "pwdA", createdAt = 100L, passwordUpdatedAt = 500L)
            )
        )
        val respSnap = SyncSnapshot(
            deviceId = "B",
            deviceName = "Tablet",
            capturedAt = 1_000L,
            categories = setOf(SyncCategory.HOSTS, SyncCategory.PASSWORDS),
            hosts = listOf(
                baseHost(id = "uuid-b", name = "Proxmox", password = "pwdB", createdAt = 200L, passwordUpdatedAt = 600L)
            )
        )

        val analysis = engine.analyze(initSnap, respSnap, lastSyncAt = null)
        assertEquals(1, analysis.conflicts.size)
        val conflict = analysis.conflicts.single() as SyncConflict.HostMatchConflict
        assertTrue(conflict.matchedByNaturalKey)
        assertEquals("uuid-a", conflict.canonicalHostId)
        assertEquals(listOf(HostFieldKey.AUTH_AND_PASSWORD), conflict.differingFields)

        val plan = engine.buildMergePlan(
            initiator = initSnap,
            responder = respSnap,
            analysis = analysis,
            resolutions = mapOf(
                conflict.conflictId to SyncResolution.HostMatchResolution(
                    conflictId = conflict.conflictId,
                    fieldChoices = mapOf(HostFieldKey.AUTH_AND_PASSWORD to SyncSide.RESPONDER)
                )
            ),
            nowMillis = 2_000L
        )

        assertTrue(engine.verifyPlanHash(plan))
        assertEquals(1, plan.hostsToUpsert.size)
        assertEquals("uuid-a", plan.hostsToUpsert.single().id)
        assertEquals(b64("pwdB"), plan.hostsToUpsert.single().passwordBase64)
        assertEquals(listOf("uuid-b"), plan.hostIdsToDelete)

        // Tampering with plan breaks hash verification
        val tampered = plan.copy(hostIdsToDelete = emptyList())
        assertFalse(engine.verifyPlanHash(tampered))
    }

    @Test
    fun `renaming parent host propagates new name to virtual host parentHostOrMac`() {
        val initSnap = SyncSnapshot(
            deviceId = "A",
            deviceName = "Pixel",
            capturedAt = 1_000L,
            categories = setOf(SyncCategory.HOSTS),
            hosts = listOf(
                baseHost(id = "pve-1", name = "PVE-Old", ip = "192.168.1.10", password = null),
                baseHost(
                    id = "vm-1",
                    name = "Debian VM",
                    ip = "192.168.1.50",
                    hostType = HostType.QEMU_KVM,
                    parentHostOrMac = "PVE-Old",
                    password = null
                )
            )
        )
        val respSnap = SyncSnapshot(
            deviceId = "B",
            deviceName = "Tablet",
            capturedAt = 1_000L,
            categories = setOf(SyncCategory.HOSTS),
            hosts = listOf(
                baseHost(id = "pve-1", name = "PVE-Tablet", ip = "192.168.1.10", password = null)
            )
        )

        val analysis = engine.analyze(initSnap, respSnap, lastSyncAt = null)
        val conflict = analysis.conflicts.single() as SyncConflict.HostMatchConflict
        val plan = engine.buildMergePlan(
            initiator = initSnap,
            responder = respSnap,
            analysis = analysis,
            resolutions = mapOf(
                conflict.conflictId to SyncResolution.HostMatchResolution(
                    conflictId = conflict.conflictId,
                    nameChoice = NameChoiceMode.CUSTOM_RENAME,
                    customName = "Proxmox-Cluster"
                )
            ),
            nowMillis = 2_000L
        )

        val pve = plan.hostsToUpsert.first { it.id == "pve-1" }
        val vm = plan.hostsToUpsert.first { it.id == "vm-1" }
        assertEquals("Proxmox-Cluster", pve.name)
        assertEquals("Proxmox-Cluster", vm.parentHostOrMac)
    }

    @Test
    fun `distinct hosts with same name trigger HostNameCollisionConflict supporting rename and replace`() {
        val initSnap = SyncSnapshot(
            deviceId = "A",
            deviceName = "Pixel",
            capturedAt = 1_000L,
            categories = setOf(SyncCategory.HOSTS),
            hosts = listOf(baseHost(id = "h1", name = "Server", ip = "192.168.1.10", password = null))
        )
        val respSnap = SyncSnapshot(
            deviceId = "B",
            deviceName = "Tablet",
            capturedAt = 1_000L,
            categories = setOf(SyncCategory.HOSTS),
            hosts = listOf(baseHost(id = "h2", name = "server", ip = "10.0.0.20", password = null))
        )

        val analysis = engine.analyze(initSnap, respSnap, lastSyncAt = null)
        val collision = analysis.conflicts.single() as SyncConflict.HostNameCollisionConflict

        // Option 1: Rename both
        val renamedPlan = engine.buildMergePlan(
            initiator = initSnap,
            responder = respSnap,
            analysis = analysis,
            resolutions = mapOf(
                collision.conflictId to SyncResolution.HostNameCollisionResolution(
                    conflictId = collision.conflictId,
                    action = CollisionAction.RENAME_BOTH,
                    initiatorNewName = "Server LAN",
                    responderNewName = "Server VPN"
                )
            )
        )
        assertEquals(setOf("Server LAN", "Server VPN"), renamedPlan.hostsToUpsert.map { it.name }.toSet())
        assertTrue(renamedPlan.hostIdsToDelete.isEmpty())

        // Option 2: Replace with Initiator
        val replacePlan = engine.buildMergePlan(
            initiator = initSnap,
            responder = respSnap,
            analysis = analysis,
            resolutions = mapOf(
                collision.conflictId to SyncResolution.HostNameCollisionResolution(
                    conflictId = collision.conflictId,
                    action = CollisionAction.REPLACE_WITH_INITIATOR
                )
            )
        )
        assertEquals(listOf("h1"), replacePlan.hostsToUpsert.map { it.id })
        assertEquals(listOf("h2"), replacePlan.hostIdsToDelete)
    }

    @Test
    fun `SSH key matched by fingerprint unifies keyId and remaps host authKeyId`() {
        val initSnap = SyncSnapshot(
            deviceId = "A",
            deviceName = "Pixel",
            capturedAt = 1_000L,
            categories = setOf(SyncCategory.HOSTS, SyncCategory.SSH_KEYS),
            sshKeys = listOf(
                SyncSshKeyRecord(
                    id = "key-a",
                    name = "Lab Key",
                    algorithm = SshKeyAlgorithm.ED25519,
                    publicKeyOpenSsh = "ssh-ed25519 AAAA",
                    fingerprintSha256 = "SHA256:samefp",
                    createdAt = 100L,
                    privateKeyBase64 = b64("priv-data")
                )
            ),
            hosts = listOf(
                baseHost(id = "h1", name = "Node1", authType = AuthType.KEY, authKeyId = "key-a", password = null)
            )
        )
        val respSnap = SyncSnapshot(
            deviceId = "B",
            deviceName = "Tablet",
            capturedAt = 1_000L,
            categories = setOf(SyncCategory.HOSTS, SyncCategory.SSH_KEYS),
            sshKeys = listOf(
                SyncSshKeyRecord(
                    id = "key-b",
                    name = "Lab Key",
                    algorithm = SshKeyAlgorithm.ED25519,
                    publicKeyOpenSsh = "ssh-ed25519 AAAA",
                    fingerprintSha256 = "SHA256:samefp",
                    createdAt = 200L,
                    privateKeyBase64 = b64("priv-data")
                )
            ),
            hosts = listOf(
                baseHost(id = "h1", name = "Node1", authType = AuthType.KEY, authKeyId = "key-b", password = null)
            )
        )

        val analysis = engine.analyze(initSnap, respSnap, lastSyncAt = null)
        // Because keyId was remapped before diffing hosts, there should be ZERO false authKeyId conflicts!
        assertTrue(analysis.conflicts.isEmpty())

        val plan = engine.buildMergePlan(initSnap, respSnap, analysis, emptyMap())
        assertEquals(listOf("key-a"), plan.sshKeysToUpsert.map { it.id })
        assertEquals(listOf("key-b"), plan.sshKeyIdsToDelete)
        assertEquals("key-a", plan.hostsToUpsert.single().authKeyId)
    }

    @Test
    fun `tombstones trigger DeletionConflict only for previously synced peers and never for new devices`() {
        val initSnap = SyncSnapshot(
            deviceId = "A",
            deviceName = "Pixel",
            capturedAt = 2_000L,
            categories = setOf(SyncCategory.HOSTS, SyncCategory.KNOWN_HOSTS),
            hosts = listOf(baseHost(id = "h-del", name = "Old Box", password = null)),
            knownHosts = listOf(SyncKnownHostRecord("192.168.1.10:22", "ssh-ed25519", "SHA256:fp1", 500L))
        )
        val respSnap = SyncSnapshot(
            deviceId = "B",
            deviceName = "Tablet",
            capturedAt = 2_000L,
            categories = setOf(SyncCategory.HOSTS, SyncCategory.KNOWN_HOSTS),
            hosts = emptyList(),
            knownHosts = listOf(SyncKnownHostRecord("192.168.1.10:22", "ssh-ed25519", "SHA256:fp2", 900L)),
            tombstones = listOf(SyncTombstoneRecord(SyncEntityType.HOST, "h-del", "Old Box", deletedAt = 1_500L))
        )

        // Fresh peer (lastSyncAt == null): tombstone ignored, only TOFU KnownHost conflict raised
        val freshAnalysis = engine.analyze(initSnap, respSnap, lastSyncAt = null)
        assertEquals(1, freshAnalysis.conflicts.size)
        assertTrue(freshAnalysis.conflicts.single() is SyncConflict.KnownHostConflict)

        // Known peer (lastSyncAt == 1_000L < deletedAt 1_500L): raises DeletionConflict AND KnownHostConflict
        val knownPeerAnalysis = engine.analyze(initSnap, respSnap, lastSyncAt = 1_000L)
        assertEquals(2, knownPeerAnalysis.conflicts.size)
        val delConflict = knownPeerAnalysis.conflicts.filterIsInstance<SyncConflict.DeletionConflict>().single()
        val khConflict = knownPeerAnalysis.conflicts.filterIsInstance<SyncConflict.KnownHostConflict>().single()

        val plan = engine.buildMergePlan(
            initiator = initSnap,
            responder = respSnap,
            analysis = knownPeerAnalysis,
            resolutions = mapOf(
                delConflict.conflictId to SyncResolution.DeletionResolution(delConflict.conflictId, DeletionAction.DELETE_ON_BOTH),
                khConflict.conflictId to SyncResolution.KnownHostResolution(khConflict.conflictId, SyncSide.RESPONDER)
            )
        )
        assertEquals(listOf("h-del"), plan.hostIdsToDelete)
        assertTrue(plan.hostsToUpsert.isEmpty())
        assertEquals("SHA256:fp2", plan.knownHostsToUpsert.single().fingerprintSha256)
    }

    @Test
    fun `settings diff detects only differing preferences and merges field choices`() {
        val initSettings = SyncAppSettingsRecord.fromDomain(
            AppSettings(connectionTimeoutSec = 15, terminalFontSizeSp = 12)
        )
        val respSettings = SyncAppSettingsRecord.fromDomain(
            AppSettings(connectionTimeoutSec = 30, terminalFontSizeSp = 16)
        )
        val initSnap = SyncSnapshot("A", "Pixel", 100L, setOf(SyncCategory.SETTINGS), settings = initSettings)
        val respSnap = SyncSnapshot("B", "Tablet", 100L, setOf(SyncCategory.SETTINGS), settings = respSettings)

        val analysis = engine.analyze(initSnap, respSnap, lastSyncAt = null)
        val conflict = analysis.conflicts.single() as SyncConflict.SettingsConflict
        assertEquals(setOf("connectionTimeoutSec", "terminalFontSizeSp"), conflict.diffs.map { it.key }.toSet())

        val plan = engine.buildMergePlan(
            initiator = initSnap,
            responder = respSnap,
            analysis = analysis,
            resolutions = mapOf(
                conflict.conflictId to SyncResolution.SettingsResolution(
                    conflictId = conflict.conflictId,
                    fieldChoices = mapOf(
                        "connectionTimeoutSec" to SyncSide.RESPONDER,
                        "terminalFontSizeSp" to SyncSide.INITIATOR
                    )
                )
            )
        )
        assertEquals(30, plan.settingsToApply?.connectionTimeoutSec)
        assertEquals(12, plan.settingsToApply?.terminalFontSizeSp)
    }
}
