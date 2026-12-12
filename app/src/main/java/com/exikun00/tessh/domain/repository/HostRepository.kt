package com.exikun00.tessh.domain.repository

import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import kotlinx.coroutines.flow.Flow

interface HostRepository {
    fun observeHosts(): Flow<List<HostConfig>>
    fun observeHost(hostId: String): Flow<HostConfig?>
    suspend fun getHostById(hostId: String): HostConfig?
    suspend fun findHostByNameOrIp(query: String): HostConfig?
    suspend fun saveHost(host: HostConfig)
    suspend fun deleteHost(hostId: String)
    suspend fun updateActiveAddressIndex(hostId: String, activeAddressIndex: Int)
    suspend fun updateHostAuth(hostId: String, authType: AuthType, authKeyId: String?)
    suspend fun markPasswordUpdated(hostId: String, updatedAt: Long = System.currentTimeMillis()) {}
}
