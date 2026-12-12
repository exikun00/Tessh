package com.exikun00.tessh.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.exikun00.tessh.data.local.entity.SshKeyEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SshKeyDao {

    @Query("SELECT * FROM ssh_keys ORDER BY createdAt DESC")
    fun observeKeys(): Flow<List<SshKeyEntity>>

    @Query("SELECT * FROM ssh_keys ORDER BY createdAt DESC")
    suspend fun getAllKeys(): List<SshKeyEntity>

    @Query("SELECT * FROM ssh_keys WHERE id = :keyId LIMIT 1")
    suspend fun getKeyById(keyId: String): SshKeyEntity?

    @Query("SELECT encryptedPrivateKeyAlias FROM ssh_keys WHERE id = :keyId LIMIT 1")
    suspend fun getPrivateKeyAlias(keyId: String): String?

    @Upsert
    suspend fun upsertKey(key: SshKeyEntity)

    @Query("DELETE FROM ssh_keys WHERE id = :keyId")
    suspend fun deleteKey(keyId: String)
}
