package com.exikun00.tessh.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sync_peers")
data class SyncPeerEntity(
    @PrimaryKey val peerDeviceId: String,
    val peerDeviceName: String,
    val lastSyncAt: Long,
    val lastSyncPlanHash: String
)
