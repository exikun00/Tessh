package com.exikun00.tessh.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "alternative_addresses",
    foreignKeys = [
        ForeignKey(
            entity = HostEntity::class,
            parentColumns = ["id"],
            childColumns = ["hostId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["hostId"]),
        Index(value = ["ip"])
    ]
)
data class AlternativeAddressEntity(
    @PrimaryKey val id: String,
    val hostId: String,
    val label: String,
    val ip: String,
    val viewerUri: String,
    val sortOrder: Int
)
