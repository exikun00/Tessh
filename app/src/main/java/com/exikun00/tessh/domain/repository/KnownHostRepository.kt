package com.exikun00.tessh.domain.repository

import com.exikun00.tessh.domain.model.KnownHost
import kotlinx.coroutines.flow.Flow

interface KnownHostRepository {
    fun observeKnownHosts(): Flow<List<KnownHost>>
    suspend fun getKnownHost(hostAndPort: String): KnownHost?
    suspend fun saveKnownHost(knownHost: KnownHost)
    suspend fun deleteKnownHost(hostAndPort: String)
    suspend fun clearAll()
}
