package com.exikun00.tessh.data.repository

import com.exikun00.tessh.data.local.dao.HostDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.local.entity.SyncTombstoneEntity
import com.exikun00.tessh.data.mapper.toAlternativeAddressEntities
import com.exikun00.tessh.data.mapper.toDomain
import com.exikun00.tessh.data.mapper.toEntity
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.sync.SyncEntityType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HostRepositoryImpl @Inject constructor(
    private val hostDao: HostDao,
    private val secureVault: SecureVault,
    private val syncDao: SyncDao
) : HostRepository {

    override fun observeHosts(): Flow<List<HostConfig>> =
        hostDao.observeHostsWithAddresses().map { list ->
            list.map { it.toDomain() }
        }

    override fun observeHost(hostId: String): Flow<HostConfig?> =
        hostDao.observeHostWithAddresses(hostId).map { it?.toDomain() }

    override suspend fun getHostById(hostId: String): HostConfig? =
        hostDao.getHostWithAddresses(hostId)?.toDomain()

    override suspend fun findHostByNameOrIp(query: String): HostConfig? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        return hostDao.findHostByNameOrIp(trimmed)?.toDomain()
    }

    override suspend fun saveHost(host: HostConfig) {
        val now = System.currentTimeMillis()
        val createdAt = hostDao.getCreatedAt(host.id) ?: now
        val existingPasswordUpdatedAt = if (host.authType == AuthType.PASSWORD) {
            hostDao.getPasswordUpdatedAt(host.id) ?: 0L
        } else {
            0L
        }
        hostDao.upsertHostWithAddresses(
            host = host.toEntity(
                createdAt = createdAt,
                updatedAt = now,
                passwordUpdatedAt = existingPasswordUpdatedAt
            ),
            addresses = host.toAlternativeAddressEntities()
        )
        syncDao.deleteTombstone(SyncEntityType.HOST, host.id)
    }

    override suspend fun deleteHost(hostId: String) {
        val existing = hostDao.getHostWithAddresses(hostId)?.host
        hostDao.deleteHostById(hostId)
        secureVault.deleteHostPassword(hostId)
        if (existing != null) {
            syncDao.upsertTombstone(
                SyncTombstoneEntity(
                    entityType = SyncEntityType.HOST,
                    entityId = hostId,
                    displayName = "${existing.name} (${existing.primaryIp})",
                    deletedAt = System.currentTimeMillis()
                )
            )
        }
    }

    override suspend fun updateActiveAddressIndex(hostId: String, activeAddressIndex: Int) {
        hostDao.updateActiveAddressIndex(hostId, activeAddressIndex)
    }

    override suspend fun updateHostAuth(hostId: String, authType: AuthType, authKeyId: String?) {
        val now = System.currentTimeMillis()
        hostDao.updateHostAuth(hostId, authType, authKeyId, now)
        if (authType != AuthType.PASSWORD) {
            hostDao.updatePasswordTimestamp(hostId, 0L, now)
        }
    }

    override suspend fun markPasswordUpdated(hostId: String, updatedAt: Long) {
        hostDao.updatePasswordTimestamp(hostId, updatedAt, updatedAt)
    }
}
