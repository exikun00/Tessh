package com.exikun00.tessh.data.local.entity

import androidx.room.Entity
import com.exikun00.tessh.domain.sync.SyncEntityType

@Entity(
    tableName = "sync_tombstones",
    primaryKeys = ["entityType", "entityId"]
)
data class SyncTombstoneEntity(
    val entityType: SyncEntityType,
    val entityId: String,
    val displayName: String,
    val deletedAt: Long
)
