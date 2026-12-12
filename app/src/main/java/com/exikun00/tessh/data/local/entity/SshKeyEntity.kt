package com.exikun00.tessh.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.exikun00.tessh.domain.model.SshKeyAlgorithm

@Entity(tableName = "ssh_keys")
data class SshKeyEntity(
    @PrimaryKey val id: String,
    val name: String,
    val algorithm: SshKeyAlgorithm,
    val publicKeyOpenSsh: String,
    val fingerprintSha256: String,
    val encryptedPrivateKeyAlias: String,
    val createdAt: Long,
    val updatedAt: Long = 0L
)
