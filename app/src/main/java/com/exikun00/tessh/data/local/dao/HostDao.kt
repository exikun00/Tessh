package com.exikun00.tessh.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.exikun00.tessh.data.local.entity.AlternativeAddressEntity
import com.exikun00.tessh.data.local.entity.HostEntity
import com.exikun00.tessh.data.local.relation.HostWithAddresses
import com.exikun00.tessh.domain.model.AuthType
import kotlinx.coroutines.flow.Flow

@Dao
interface HostDao {

    @Transaction
    @Query("SELECT * FROM hosts ORDER BY createdAt ASC, name ASC")
    fun observeHostsWithAddresses(): Flow<List<HostWithAddresses>>

    @Transaction
    @Query("SELECT * FROM hosts ORDER BY createdAt ASC, name ASC")
    suspend fun getAllHostsWithAddresses(): List<HostWithAddresses>

    @Transaction
    @Query("SELECT * FROM hosts WHERE id = :hostId LIMIT 1")
    fun observeHostWithAddresses(hostId: String): Flow<HostWithAddresses?>

    @Transaction
    @Query("SELECT * FROM hosts WHERE id = :hostId LIMIT 1")
    suspend fun getHostWithAddresses(hostId: String): HostWithAddresses?

    @Transaction
    @Query(
        """
        SELECT DISTINCT h.* FROM hosts h
        LEFT JOIN alternative_addresses a ON h.id = a.hostId
        WHERE LOWER(h.name) = LOWER(:query)
           OR h.primaryIp = :query
           OR a.ip = :query
        LIMIT 1
        """
    )
    suspend fun findHostByNameOrIp(query: String): HostWithAddresses?

    @Query("SELECT createdAt FROM hosts WHERE id = :hostId LIMIT 1")
    suspend fun getCreatedAt(hostId: String): Long?

    @Query("SELECT passwordUpdatedAt FROM hosts WHERE id = :hostId LIMIT 1")
    suspend fun getPasswordUpdatedAt(hostId: String): Long?

    @Query("UPDATE hosts SET passwordUpdatedAt = :passwordUpdatedAt, updatedAt = :updatedAt WHERE id = :hostId")
    suspend fun updatePasswordTimestamp(hostId: String, passwordUpdatedAt: Long, updatedAt: Long)

    @Upsert
    suspend fun upsertHost(host: HostEntity)

    @Query("DELETE FROM alternative_addresses WHERE hostId = :hostId")
    suspend fun deleteAddressesForHost(hostId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAddresses(addresses: List<AlternativeAddressEntity>)

    @Transaction
    suspend fun upsertHostWithAddresses(
        host: HostEntity,
        addresses: List<AlternativeAddressEntity>
    ) {
        upsertHost(host)
        deleteAddressesForHost(host.id)
        if (addresses.isNotEmpty()) {
            insertAddresses(addresses)
        }
    }

    @Query("DELETE FROM hosts WHERE id = :hostId")
    suspend fun deleteHostById(hostId: String)

    @Query("UPDATE hosts SET activeAddressIndex = :activeAddressIndex WHERE id = :hostId")
    suspend fun updateActiveAddressIndex(hostId: String, activeAddressIndex: Int)

    @Query("UPDATE hosts SET authType = :authType, authKeyId = :authKeyId, updatedAt = :updatedAt WHERE id = :hostId")
    suspend fun updateHostAuth(hostId: String, authType: AuthType, authKeyId: String?, updatedAt: Long = System.currentTimeMillis())
}
