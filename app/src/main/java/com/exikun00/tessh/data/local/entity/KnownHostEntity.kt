package com.exikun00.tessh.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "known_hosts")
data class KnownHostEntity(
    @PrimaryKey val hostAndPort: String,
    val keyType: String,
    val fingerprintSha256: String,
    val trustedAt: Long
)
