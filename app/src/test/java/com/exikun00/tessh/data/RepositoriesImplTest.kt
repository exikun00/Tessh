package com.exikun00.tessh.data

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
import com.exikun00.tessh.data.repository.HostRepositoryImpl
import com.exikun00.tessh.data.repository.KnownHostRepositoryImpl
import com.exikun00.tessh.data.repository.SnippetRepositoryImpl
import com.exikun00.tessh.data.repository.SshKeyRepositoryImpl
import com.exikun00.tessh.domain.model.AlternativeAddress
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.sync.SyncEntityType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoriesImplTest {

    @Test
    fun `HostRepositoryImpl saves updates routes and cleans vault password on delete`() = runTest {
        val hostDao = InMemoryHostDao()
        val vault = InMemorySecureVault()
        val syncDao = InMemorySyncDao()
        val repo = HostRepositoryImpl(hostDao, vault, syncDao)

        val host = HostConfig(
            id = "h-1",
            name = "PVE-Node-01",
            primaryIp = "192.168.10.5",
            hostType = HostType.PHYSICAL_SERVER,
            parentHostOrMac = "AA:BB:CC:11:22:33",
            authType = AuthType.PASSWORD,
            alternativeAddresses = listOf(
                AlternativeAddress("a-1", "VPN", "10.0.0.5", "vnc://10.0.0.5:5900")
            )
        )

        vault.storeHostPassword(host.id, "secret".toCharArray())
        repo.saveHost(host)

        assertEquals(host, repo.getHostById("h-1"))
        assertEquals(host, repo.findHostByNameOrIp("pve-node-01"))
        assertEquals(host, repo.findHostByNameOrIp("10.0.0.5"))
        assertNull(repo.findHostByNameOrIp("   "))

        repo.updateActiveAddressIndex("h-1", 0)
        assertEquals(0, repo.observeHost("h-1").first()?.activeAddressIndex)

        repo.updateHostAuth("h-1", AuthType.KEY, "key-99")
        val updated = repo.getHostById("h-1")
        assertEquals(AuthType.KEY, updated?.authType)
        assertEquals("key-99", updated?.authKeyId)

        assertTrue(vault.hasHostPassword("h-1"))
        repo.deleteHost("h-1")
        assertNull(repo.getHostById("h-1"))
        assertFalse(vault.hasHostPassword("h-1"))
        assertEquals(1, syncDao.getAllTombstones().count { it.entityType == SyncEntityType.HOST && it.entityId == "h-1" })
    }

    @Test
    fun `SnippetRepositoryImpl appends trimmed snippets in sortOrder and deletes cleanly`() = runTest {
        val dao = InMemorySnippetDao()
        val syncDao = InMemorySyncDao()
        val repo = SnippetRepositoryImpl(dao, syncDao)

        val first = repo.addSnippet("  df  ", "  df -h  ")
        val second = repo.addSnippet("uptime", "uptime -p")

        assertEquals("df", first.label)
        assertEquals("df -h", first.command)
        assertEquals(listOf("df", "uptime"), repo.observeSnippets().first().map { it.label })

        repo.deleteSnippet(first.id)
        assertEquals(listOf(second), repo.observeSnippets().first())
    }

    @Test
    fun `SshKeyRepositoryImpl saves retrieves alias and deletes vault blob on key delete`() = runTest {
        val dao = InMemorySshKeyDao()
        val vault = InMemorySecureVault()
        val syncDao = InMemorySyncDao()
        val repo = SshKeyRepositoryImpl(dao, vault, syncDao)

        val record = SshKeyRecord(
            id = "k-1",
            name = "ops-ed25519",
            algorithm = SshKeyAlgorithm.ED25519,
            publicKeyOpenSsh = "ssh-ed25519 AAAA ops-ed25519",
            fingerprintSha256 = "SHA256:test"
        )
        vault.storePrivateKey("alias-k-1", byteArrayOf(1, 2, 3))
        repo.saveKey(record, "alias-k-1")

        assertEquals(record, repo.getKeyById("k-1"))
        assertEquals("alias-k-1", repo.getPrivateKeyAlias("k-1"))
        assertNotNull(vault.getPrivateKey("alias-k-1"))

        repo.deleteKey("k-1")
        assertNull(repo.getKeyById("k-1"))
        assertNull(vault.getPrivateKey("alias-k-1"))
    }

    @Test
    fun `KnownHostRepositoryImpl supports TOFU save lookup delete and clearAll`() = runTest {
        val dao = InMemoryKnownHostDao()
        val syncDao = InMemorySyncDao()
        val repo = KnownHostRepositoryImpl(dao, syncDao)

        val kh1 = KnownHost("192.168.1.10:22", "ssh-ed25519", "SHA256:aaa", 100L)
        val kh2 = KnownHost("192.168.1.11:22", "ssh-rsa", "SHA256:bbb", 200L)
        repo.saveKnownHost(kh1)
        repo.saveKnownHost(kh2)

        assertEquals(kh1, repo.getKnownHost("192.168.1.10:22"))
        assertEquals(2, repo.observeKnownHosts().first().size)

        repo.deleteKnownHost("192.168.1.10:22")
        assertNull(repo.getKnownHost("192.168.1.10:22"))

        repo.clearAll()
        assertTrue(repo.observeKnownHosts().first().isEmpty())
    }

    private class InMemorySecureVault : SecureVault {
        private val passwords = mutableMapOf<String, CharArray>()
        private val keys = mutableMapOf<String, ByteArray>()

        override suspend fun storeHostPassword(hostId: String, password: CharArray) {
            passwords[hostId] = password.copyOf()
        }

        override suspend fun getHostPassword(hostId: String): CharArray? =
            passwords[hostId]?.copyOf()

        override suspend fun hasHostPassword(hostId: String): Boolean =
            passwords.containsKey(hostId)

        override suspend fun deleteHostPassword(hostId: String) {
            passwords.remove(hostId)?.fill('\u0000')
        }

        override suspend fun storePrivateKey(alias: String, privateKeyBytes: ByteArray) {
            keys[alias] = privateKeyBytes.copyOf()
        }

        override suspend fun getPrivateKey(alias: String): ByteArray? =
            keys[alias]?.copyOf()

        override suspend fun deletePrivateKey(alias: String) {
            keys.remove(alias)?.fill(0)
        }
    }

    private class InMemoryHostDao : HostDao {
        private val hosts = MutableStateFlow<Map<String, HostEntity>>(emptyMap())
        private val addresses = MutableStateFlow<Map<String, List<AlternativeAddressEntity>>>(emptyMap())

        override fun observeHostsWithAddresses(): Flow<List<HostWithAddresses>> =
            hosts.map { map ->
                map.values.sortedWith(compareBy<HostEntity> { it.createdAt }.thenBy { it.name })
                    .map { HostWithAddresses(it, addresses.value[it.id].orEmpty()) }
            }

        override suspend fun getAllHostsWithAddresses(): List<HostWithAddresses> =
            hosts.value.values.sortedWith(compareBy<HostEntity> { it.createdAt }.thenBy { it.name })
                .map { HostWithAddresses(it, addresses.value[it.id].orEmpty()) }

        override fun observeHostWithAddresses(hostId: String): Flow<HostWithAddresses?> =
            hosts.map { map ->
                map[hostId]?.let { HostWithAddresses(it, addresses.value[hostId].orEmpty()) }
            }

        override suspend fun getHostWithAddresses(hostId: String): HostWithAddresses? =
            hosts.value[hostId]?.let { HostWithAddresses(it, addresses.value[hostId].orEmpty()) }

        override suspend fun findHostByNameOrIp(query: String): HostWithAddresses? =
            hosts.value.values.firstOrNull { entity ->
                entity.name.equals(query, ignoreCase = true) ||
                    entity.primaryIp == query ||
                    addresses.value[entity.id].orEmpty().any { it.ip == query }
            }?.let { HostWithAddresses(it, addresses.value[it.id].orEmpty()) }

        override suspend fun getCreatedAt(hostId: String): Long? = hosts.value[hostId]?.createdAt

        override suspend fun getPasswordUpdatedAt(hostId: String): Long? =
            hosts.value[hostId]?.passwordUpdatedAt

        override suspend fun updatePasswordTimestamp(
            hostId: String,
            passwordUpdatedAt: Long,
            updatedAt: Long
        ) {
            val existing = hosts.value[hostId] ?: return
            hosts.value = hosts.value + (
                hostId to existing.copy(
                    passwordUpdatedAt = passwordUpdatedAt,
                    updatedAt = updatedAt
                )
            )
        }

        override suspend fun upsertHost(host: HostEntity) {
            hosts.value = hosts.value + (host.id to host)
        }

        override suspend fun deleteAddressesForHost(hostId: String) {
            addresses.value = addresses.value - hostId
        }

        override suspend fun insertAddresses(addresses: List<AlternativeAddressEntity>) {
            val grouped = addresses.groupBy { it.hostId }
            this.addresses.value = this.addresses.value + grouped
        }

        override suspend fun deleteHostById(hostId: String) {
            hosts.value = hosts.value - hostId
            addresses.value = addresses.value - hostId
        }

        override suspend fun updateActiveAddressIndex(hostId: String, activeAddressIndex: Int) {
            val existing = hosts.value[hostId] ?: return
            hosts.value = hosts.value + (hostId to existing.copy(activeAddressIndex = activeAddressIndex))
        }

        override suspend fun updateHostAuth(
            hostId: String,
            authType: AuthType,
            authKeyId: String?,
            updatedAt: Long
        ) {
            val existing = hosts.value[hostId] ?: return
            hosts.value = hosts.value + (
                hostId to existing.copy(
                    authType = authType,
                    authKeyId = authKeyId,
                    updatedAt = updatedAt
                )
            )
        }
    }

    private class InMemorySnippetDao : SnippetDao {
        private val items = MutableStateFlow<List<CommandSnippetEntity>>(emptyList())

        override fun observeSnippets(): Flow<List<CommandSnippetEntity>> =
            items.map { list -> list.sortedBy { it.sortOrder } }

        override suspend fun getAllSnippets(): List<CommandSnippetEntity> =
            items.value.sortedBy { it.sortOrder }

        override suspend fun getSnippetById(snippetId: String): CommandSnippetEntity? =
            items.value.firstOrNull { it.id == snippetId }

        override suspend fun getMaxSortOrder(): Int =
            items.value.maxOfOrNull { it.sortOrder } ?: -1

        override suspend fun insertSnippet(snippet: CommandSnippetEntity) {
            items.value = items.value.filterNot { it.id == snippet.id } + snippet
        }

        override suspend fun deleteSnippet(snippetId: String) {
            items.value = items.value.filterNot { it.id == snippetId }
        }
    }

    private class InMemorySshKeyDao : SshKeyDao {
        private val items = MutableStateFlow<Map<String, SshKeyEntity>>(emptyMap())

        override fun observeKeys(): Flow<List<SshKeyEntity>> =
            items.map { it.values.sortedByDescending { k -> k.createdAt } }

        override suspend fun getAllKeys(): List<SshKeyEntity> =
            items.value.values.sortedByDescending { k -> k.createdAt }

        override suspend fun getKeyById(keyId: String): SshKeyEntity? = items.value[keyId]

        override suspend fun getPrivateKeyAlias(keyId: String): String? =
            items.value[keyId]?.encryptedPrivateKeyAlias

        override suspend fun upsertKey(key: SshKeyEntity) {
            items.value = items.value + (key.id to key)
        }

        override suspend fun deleteKey(keyId: String) {
            items.value = items.value - keyId
        }
    }

    private class InMemoryKnownHostDao : KnownHostDao {
        private val items = MutableStateFlow<Map<String, KnownHostEntity>>(emptyMap())

        override fun observeKnownHosts(): Flow<List<KnownHostEntity>> =
            items.map { it.values.sortedByDescending { k -> k.trustedAt } }

        override suspend fun getAllKnownHosts(): List<KnownHostEntity> =
            items.value.values.sortedByDescending { k -> k.trustedAt }

        override suspend fun getKnownHost(hostAndPort: String): KnownHostEntity? =
            items.value[hostAndPort]

        override suspend fun upsertKnownHost(knownHost: KnownHostEntity) {
            items.value = items.value + (knownHost.hostAndPort to knownHost)
        }

        override suspend fun deleteKnownHost(hostAndPort: String) {
            items.value = items.value - hostAndPort
        }

        override suspend fun clearAll() {
            items.value = emptyMap()
        }
    }

    private class InMemorySyncDao : SyncDao {
        private val peers = MutableStateFlow<Map<String, SyncPeerEntity>>(emptyMap())
        private val tombstones = MutableStateFlow<Map<Pair<SyncEntityType, String>, SyncTombstoneEntity>>(emptyMap())

        override fun observePeers(): Flow<List<SyncPeerEntity>> =
            peers.map { it.values.sortedByDescending { p -> p.lastSyncAt } }

        override suspend fun getPeer(peerDeviceId: String): SyncPeerEntity? = peers.value[peerDeviceId]

        override suspend fun upsertPeer(peer: SyncPeerEntity) {
            peers.value = peers.value + (peer.peerDeviceId to peer)
        }

        override suspend fun getAllTombstones(): List<SyncTombstoneEntity> =
            tombstones.value.values.sortedByDescending { it.deletedAt }

        override suspend fun getTombstonesSince(sinceMillis: Long): List<SyncTombstoneEntity> =
            tombstones.value.values.filter { it.deletedAt > sinceMillis }.sortedByDescending { it.deletedAt }

        override suspend fun upsertTombstone(tombstone: SyncTombstoneEntity) {
            tombstones.value = tombstones.value + ((tombstone.entityType to tombstone.entityId) to tombstone)
        }

        override suspend fun deleteTombstone(entityType: SyncEntityType, entityId: String) {
            tombstones.value = tombstones.value - (entityType to entityId)
        }
    }
}
