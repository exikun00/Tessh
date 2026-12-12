package com.exikun00.tessh.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.exikun00.tessh.data.local.entity.SyncPeerEntity
import com.exikun00.tessh.data.local.entity.SyncTombstoneEntity
import com.exikun00.tessh.domain.sync.SyncEntityType
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncDao {

    @Query("SELECT * FROM sync_peers ORDER BY lastSyncAt DESC")
    fun observePeers(): Flow<List<SyncPeerEntity>>

    @Query("SELECT * FROM sync_peers WHERE peerDeviceId = :peerDeviceId LIMIT 1")
    suspend fun getPeer(peerDeviceId: String): SyncPeerEntity?

    @Upsert
    suspend fun upsertPeer(peer: SyncPeerEntity)

    @Query("SELECT * FROM sync_tombstones ORDER BY deletedAt DESC")
    suspend fun getAllTombstones(): List<SyncTombstoneEntity>

    @Query("SELECT * FROM sync_tombstones WHERE deletedAt > :sinceMillis ORDER BY deletedAt DESC")
    suspend fun getTombstonesSince(sinceMillis: Long): List<SyncTombstoneEntity>

    @Upsert
    suspend fun upsertTombstone(tombstone: SyncTombstoneEntity)

    @Query("DELETE FROM sync_tombstones WHERE entityType = :entityType AND entityId = :entityId")
    suspend fun deleteTombstone(entityType: SyncEntityType, entityId: String)
}
