package com.exikun00.tessh.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.exikun00.tessh.data.local.entity.KnownHostEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface KnownHostDao {

    @Query("SELECT * FROM known_hosts ORDER BY trustedAt DESC")
    fun observeKnownHosts(): Flow<List<KnownHostEntity>>

    @Query("SELECT * FROM known_hosts ORDER BY trustedAt DESC")
    suspend fun getAllKnownHosts(): List<KnownHostEntity>

    @Query("SELECT * FROM known_hosts WHERE hostAndPort = :hostAndPort LIMIT 1")
    suspend fun getKnownHost(hostAndPort: String): KnownHostEntity?

    @Upsert
    suspend fun upsertKnownHost(knownHost: KnownHostEntity)

    @Query("DELETE FROM known_hosts WHERE hostAndPort = :hostAndPort")
    suspend fun deleteKnownHost(hostAndPort: String)

    @Query("DELETE FROM known_hosts")
    suspend fun clearAll()
}
