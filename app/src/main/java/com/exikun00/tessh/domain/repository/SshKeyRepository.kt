package com.exikun00.tessh.domain.repository

import com.exikun00.tessh.domain.model.SshKeyRecord
import kotlinx.coroutines.flow.Flow

interface SshKeyRepository {
    fun observeKeys(): Flow<List<SshKeyRecord>>
    suspend fun getKeyById(keyId: String): SshKeyRecord?
    suspend fun getPrivateKeyAlias(keyId: String): String?
    suspend fun saveKey(record: SshKeyRecord, encryptedPrivateKeyAlias: String)
    suspend fun deleteKey(keyId: String)
}
