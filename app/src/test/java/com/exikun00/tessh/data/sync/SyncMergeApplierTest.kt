package com.exikun00.tessh.data.sync

import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.data.local.dao.HostDao
import com.exikun00.tessh.data.local.dao.KnownHostDao
import com.exikun00.tessh.data.local.dao.SnippetDao
import com.exikun00.tessh.data.local.dao.SshKeyDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.local.entity.AlternativeAddressEntity
import com.exikun00.tessh.data.local.entity.CommandSnippetEntity
import com.exikun00.tessh.data.local.entity.HostEntity
import com.exikun00.tessh.data.local.entity.KnownHostEntity
import com.exikun00.tessh.data.local.entity.SshKeyEntity
import com.exikun00.tessh.data.local.entity.SyncPeerEntity
import com.exikun00.tessh.data.local.entity.SyncTombstoneEntity
import com.exikun00.tessh.data.local.relation.HostWithAddresses
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.sync.SyncAppSettingsRecord
import com.exikun00.tessh.domain.sync.SyncCategory
import com.exikun00.tessh.domain.sync.SyncEntityType
import com.exikun00.tessh.domain.sync.SyncHostRecord
import com.exikun00.tessh.domain.sync.SyncMergePlan
import com.exikun00.tessh.domain.sync.SyncSshKeyRecord
import com.exikun00.tessh.domain.usecase.FakeSecureVault
import com.exikun00.tessh.domain.usecase.FakeSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets

class SyncMergeApplierTest {

    @Test
    fun `applyPlan commits secrets, cleans orphaned UUID passwords, and guards biometric setting`() = runTest {
        val hostDao = FakeHostDao()
        val keyDao = FakeSshKeyDao()
        val snippetDao = FakeSnippetDao()
        val knownHostDao = FakeKnownHostDao()
        val syncDao = FakeSyncDao()
        val vault = FakeSecureVault()
        val settingsRepo = FakeSettingsRepository(AppSettings())

        // Pre-existing orphaned password for old host UUID
        vault.storeHostPassword("old-host-uuid", "old-pwd".toCharArray())

        val applier = SyncMergeApplier(
            transactionRunner = object : SyncTransactionRunner {
                override suspend fun <T> runInTransaction(block: suspend () -> T): T = block()
            },
            hostDao = hostDao,
            sshKeyDao = keyDao,
            snippetDao = snippetDao,
            knownHostDao = knownHostDao,
            syncDao = syncDao,
            secureVault = vault,
            settingsRepository = settingsRepo,
            biometricChecker = object : BiometricCapabilityChecker {
                override fun isDeviceBiometricAvailable(): Boolean = false
            }
        )

        val plan = SyncMergePlan(
            categories = SyncCategory.entries.toSet(),
            includePasswords = true,
            hostsToUpsert = listOf(
                SyncHostRecord(
                    id = "canonical-host",
                    name = "Proxmox",
                    primaryIp = "192.168.1.10",
                    hostType = HostType.PROXMOX_VE,
                    authType = AuthType.PASSWORD,
                    passwordBase64 = SyncCrypto.toBase64("new-secret".toByteArray(StandardCharsets.UTF_8))
                )
            ),
            hostIdsToDelete = listOf("old-host-uuid"),
            sshKeysToUpsert = listOf(
                SyncSshKeyRecord(
                    id = "key-1",
                    name = "Ops",
                    algorithm = SshKeyAlgorithm.ED25519,
                    publicKeyOpenSsh = "ssh-ed25519 AAAA",
                    fingerprintSha256 = "SHA256:fp",
                    privateKeyBase64 = SyncCrypto.toBase64(byteArrayOf(10, 20, 30))
                )
            ),
            sshKeyIdsToDelete = emptyList(),
            snippetsToUpsert = emptyList(),
            snippetIdsToDelete = emptyList(),
            knownHostsToUpsert = emptyList(),
            knownHostKeysToDelete = emptyList(),
            settingsToApply = SyncAppSettingsRecord.fromDomain(
                AppSettings(requireBiometricForCredentials = true, connectionTimeoutSec = 25)
            ),
            tombstonesToClear = emptyList(),
            tombstonesToRecord = emptyList(),
            summaryItems = emptyList(),
            planHash = "abc123"
        )

        val result = applier.applyPlan(plan, peerDeviceId = "peer-1", peerDeviceName = "Tablet")
        assertTrue(result.biometricSettingAdjusted)
        assertFalse(settingsRepo.getSettings().requireBiometricForCredentials)
        assertEquals(25, settingsRepo.getSettings().connectionTimeoutSec)
        assertEquals("new-secret", String(vault.getHostPassword("canonical-host")!!))
        assertFalse(vault.hasHostPassword("old-host-uuid"))
        assertArrayEquals(byteArrayOf(10, 20, 30), vault.getPrivateKey("ssh_key_key-1"))
        assertNotNull(syncDao.getPeer("peer-1"))
    }

    @Test
    fun `applyPlan rolls back newly stored vault secrets if Room transaction fails`() = runTest {
        val vault = FakeSecureVault()
        val applier = SyncMergeApplier(
            transactionRunner = object : SyncTransactionRunner {
                override suspend fun <T> runInTransaction(block: suspend () -> T): T {
                    throw IllegalStateException("Simulated SQLite failure")
                }
            },
            hostDao = FakeHostDao(),
            sshKeyDao = FakeSshKeyDao(),
            snippetDao = FakeSnippetDao(),
            knownHostDao = FakeKnownHostDao(),
            syncDao = FakeSyncDao(),
            secureVault = vault,
            settingsRepository = FakeSettingsRepository(),
            biometricChecker = object : BiometricCapabilityChecker {
                override fun isDeviceBiometricAvailable(): Boolean = true
            }
        )

        val plan = SyncMergePlan(
            categories = setOf(SyncCategory.HOSTS, SyncCategory.PASSWORDS),
            includePasswords = true,
            hostsToUpsert = listOf(
                SyncHostRecord(
                    id = "rollback-host",
                    name = "Test",
                    primaryIp = "10.0.0.1",
                    hostType = HostType.PHYSICAL_SERVER,
                    authType = AuthType.PASSWORD,
                    passwordBase64 = SyncCrypto.toBase64("must-rollback".toByteArray(StandardCharsets.UTF_8))
                )
            ),
            hostIdsToDelete = emptyList(),
            sshKeysToUpsert = emptyList(),
            sshKeyIdsToDelete = emptyList(),
            snippetsToUpsert = emptyList(),
            snippetIdsToDelete = emptyList(),
            knownHostsToUpsert = emptyList(),
            knownHostKeysToDelete = emptyList(),
            settingsToApply = null,
            tombstonesToClear = emptyList(),
            tombstonesToRecord = emptyList(),
            summaryItems = emptyList(),
            planHash = "hash"
        )

        try {
            applier.applyPlan(plan, "peer-1", "Tablet")
            fail("Expected simulated SQLite failure")
        } catch (_: IllegalStateException) {
            // Expected
        }
        assertNull(vault.getHostPassword("rollback-host"))
    }

    private class FakeHostDao : HostDao {
        private val hosts = MutableStateFlow<Map<String, HostEntity>>(emptyMap())
        private val addrs = MutableStateFlow<Map<String, List<AlternativeAddressEntity>>>(emptyMap())
        override fun observeHostsWithAddresses(): Flow<List<HostWithAddresses>> =
            hosts.map { it.values.map { h -> HostWithAddresses(h, addrs.value[h.id].orEmpty()) } }
        override suspend fun getAllHostsWithAddresses(): List<HostWithAddresses> =
            hosts.value.values.map { h -> HostWithAddresses(h, addrs.value[h.id].orEmpty()) }
        override fun observeHostWithAddresses(hostId: String): Flow<HostWithAddresses?> =
            hosts.map { it[hostId]?.let { h -> HostWithAddresses(h, addrs.value[hostId].orEmpty()) } }
        override suspend fun getHostWithAddresses(hostId: String): HostWithAddresses? =
            hosts.value[hostId]?.let { HostWithAddresses(it, addrs.value[hostId].orEmpty()) }
        override suspend fun findHostByNameOrIp(query: String): HostWithAddresses? = null
        override suspend fun getCreatedAt(hostId: String): Long? = hosts.value[hostId]?.createdAt
        override suspend fun getPasswordUpdatedAt(hostId: String): Long? = hosts.value[hostId]?.passwordUpdatedAt
        override suspend fun updatePasswordTimestamp(hostId: String, passwordUpdatedAt: Long, updatedAt: Long) {
            hosts.value[hostId]?.let {
                hosts.value = hosts.value + (hostId to it.copy(passwordUpdatedAt = passwordUpdatedAt, updatedAt = updatedAt))
            }
        }
        override suspend fun upsertHost(host: HostEntity) { hosts.value = hosts.value + (host.id to host) }
        override suspend fun deleteAddressesForHost(hostId: String) { addrs.value = addrs.value - hostId }
        override suspend fun insertAddresses(addresses: List<AlternativeAddressEntity>) {
            addrs.value = addrs.value + addresses.groupBy { it.hostId }
        }
        override suspend fun deleteHostById(hostId: String) {
            hosts.value = hosts.value - hostId
            addrs.value = addrs.value - hostId
        }
        override suspend fun updateActiveAddressIndex(hostId: String, activeAddressIndex: Int) = Unit
        override suspend fun updateHostAuth(hostId: String, authType: AuthType, authKeyId: String?, updatedAt: Long) = Unit
    }

    private class FakeSshKeyDao : SshKeyDao {
        private val map = MutableStateFlow<Map<String, SshKeyEntity>>(emptyMap())
        override fun observeKeys(): Flow<List<SshKeyEntity>> = map.map { it.values.toList() }
        override suspend fun getAllKeys(): List<SshKeyEntity> = map.value.values.toList()
        override suspend fun getKeyById(keyId: String): SshKeyEntity? = map.value[keyId]
        override suspend fun getPrivateKeyAlias(keyId: String): String? = map.value[keyId]?.encryptedPrivateKeyAlias
        override suspend fun upsertKey(key: SshKeyEntity) { map.value = map.value + (key.id to key) }
        override suspend fun deleteKey(keyId: String) { map.value = map.value - keyId }
    }

    private class FakeSnippetDao : SnippetDao {
        private val items = MutableStateFlow<List<CommandSnippetEntity>>(emptyList())
        override fun observeSnippets(): Flow<List<CommandSnippetEntity>> = items
        override suspend fun getAllSnippets(): List<CommandSnippetEntity> = items.value
        override suspend fun getSnippetById(snippetId: String): CommandSnippetEntity? =
            items.value.firstOrNull { it.id == snippetId }
        override suspend fun getMaxSortOrder(): Int = items.value.maxOfOrNull { it.sortOrder } ?: -1
        override suspend fun insertSnippet(snippet: CommandSnippetEntity) {
            items.value = items.value.filterNot { it.id == snippet.id } + snippet
        }
        override suspend fun deleteSnippet(snippetId: String) {
            items.value = items.value.filterNot { it.id == snippetId }
        }
    }

    private class FakeKnownHostDao : KnownHostDao {
        private val map = MutableStateFlow<Map<String, KnownHostEntity>>(emptyMap())
        override fun observeKnownHosts(): Flow<List<KnownHostEntity>> = map.map { it.values.toList() }
        override suspend fun getAllKnownHosts(): List<KnownHostEntity> = map.value.values.toList()
        override suspend fun getKnownHost(hostAndPort: String): KnownHostEntity? = map.value[hostAndPort]
        override suspend fun upsertKnownHost(knownHost: KnownHostEntity) {
            map.value = map.value + (knownHost.hostAndPort to knownHost)
        }
        override suspend fun deleteKnownHost(hostAndPort: String) { map.value = map.value - hostAndPort }
        override suspend fun clearAll() { map.value = emptyMap() }
    }

    private class FakeSyncDao : SyncDao {
        private val peers = MutableStateFlow<Map<String, SyncPeerEntity>>(emptyMap())
        private val tombstones = MutableStateFlow<Map<Pair<SyncEntityType, String>, SyncTombstoneEntity>>(emptyMap())
        override fun observePeers(): Flow<List<SyncPeerEntity>> = peers.map { it.values.toList() }
        override suspend fun getPeer(peerDeviceId: String): SyncPeerEntity? = peers.value[peerDeviceId]
        override suspend fun upsertPeer(peer: SyncPeerEntity) { peers.value = peers.value + (peer.peerDeviceId to peer) }
        override suspend fun getAllTombstones(): List<SyncTombstoneEntity> = tombstones.value.values.toList()
        override suspend fun getTombstonesSince(sinceMillis: Long): List<SyncTombstoneEntity> =
            tombstones.value.values.filter { it.deletedAt > sinceMillis }
        override suspend fun upsertTombstone(tombstone: SyncTombstoneEntity) {
            tombstones.value = tombstones.value + ((tombstone.entityType to tombstone.entityId) to tombstone)
        }
        override suspend fun deleteTombstone(entityType: SyncEntityType, entityId: String) {
            tombstones.value = tombstones.value - (entityType to entityId)
        }
    }
}
