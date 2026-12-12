package com.exikun00.tessh.data.repository

import com.exikun00.tessh.data.local.dao.KnownHostDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.local.entity.SyncTombstoneEntity
import com.exikun00.tessh.data.mapper.toDomain
import com.exikun00.tessh.data.mapper.toEntity
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.repository.KnownHostRepository
import com.exikun00.tessh.domain.sync.SyncEntityType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class KnownHostRepositoryImpl @Inject constructor(
    private val knownHostDao: KnownHostDao,
    private val syncDao: SyncDao
) : KnownHostRepository {

    override fun observeKnownHosts(): Flow<List<KnownHost>> =
        knownHostDao.observeKnownHosts().map { list ->
            list.map { it.toDomain() }
        }

    override suspend fun getKnownHost(hostAndPort: String): KnownHost? =
        knownHostDao.getKnownHost(hostAndPort)?.toDomain()

    override suspend fun saveKnownHost(knownHost: KnownHost) {
        knownHostDao.upsertKnownHost(knownHost.toEntity())
        syncDao.deleteTombstone(SyncEntityType.KNOWN_HOST, knownHost.hostAndPort)
    }

    override suspend fun deleteKnownHost(hostAndPort: String) {
        val existing = knownHostDao.getKnownHost(hostAndPort)
        knownHostDao.deleteKnownHost(hostAndPort)
        if (existing != null) {
            syncDao.upsertTombstone(
                SyncTombstoneEntity(
                    entityType = SyncEntityType.KNOWN_HOST,
                    entityId = hostAndPort,
                    displayName = hostAndPort,
                    deletedAt = System.currentTimeMillis()
                )
            )
        }
    }

    override suspend fun clearAll() {
        val existing = knownHostDao.getAllKnownHosts()
        knownHostDao.clearAll()
        val now = System.currentTimeMillis()
        for (item in existing) {
            syncDao.upsertTombstone(
                SyncTombstoneEntity(
                    entityType = SyncEntityType.KNOWN_HOST,
                    entityId = item.hostAndPort,
                    displayName = item.hostAndPort,
                    deletedAt = now
                )
            )
        }
    }
}
