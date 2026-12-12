package com.exikun00.tessh.data.repository

import com.exikun00.tessh.data.local.dao.SshKeyDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.local.entity.SyncTombstoneEntity
import com.exikun00.tessh.data.mapper.toDomain
import com.exikun00.tessh.data.mapper.toEntity
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.sync.SyncEntityType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SshKeyRepositoryImpl @Inject constructor(
    private val sshKeyDao: SshKeyDao,
    private val secureVault: SecureVault,
    private val syncDao: SyncDao
) : SshKeyRepository {

    override fun observeKeys(): Flow<List<SshKeyRecord>> =
        sshKeyDao.observeKeys().map { list ->
            list.map { it.toDomain() }
        }

    override suspend fun getKeyById(keyId: String): SshKeyRecord? =
        sshKeyDao.getKeyById(keyId)?.toDomain()

    override suspend fun getPrivateKeyAlias(keyId: String): String? =
        sshKeyDao.getPrivateKeyAlias(keyId)

    override suspend fun saveKey(record: SshKeyRecord, encryptedPrivateKeyAlias: String) {
        val now = System.currentTimeMillis()
        val createdAt = sshKeyDao.getKeyById(record.id)?.createdAt ?: now
        sshKeyDao.upsertKey(
            record.toEntity(
                encryptedPrivateKeyAlias = encryptedPrivateKeyAlias,
                createdAt = createdAt,
                updatedAt = now
            )
        )
        syncDao.deleteTombstone(SyncEntityType.SSH_KEY, record.id)
    }

    override suspend fun deleteKey(keyId: String) {
        val existing = sshKeyDao.getKeyById(keyId)
        val alias = existing?.encryptedPrivateKeyAlias ?: sshKeyDao.getPrivateKeyAlias(keyId)
        sshKeyDao.deleteKey(keyId)
        if (alias != null) {
            secureVault.deletePrivateKey(alias)
        }
        if (existing != null) {
            syncDao.upsertTombstone(
                SyncTombstoneEntity(
                    entityType = SyncEntityType.SSH_KEY,
                    entityId = keyId,
                    displayName = existing.name,
                    deletedAt = System.currentTimeMillis()
                )
            )
        }
    }
}
