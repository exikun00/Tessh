package com.exikun00.tessh.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostType

/**
 * Room representation of a managed host.
 * Never stores plaintext passwords or private key material — secrets live exclusively in SecureVault.
 */
@Entity(tableName = "hosts")
data class HostEntity(
    @PrimaryKey val id: String,
    val name: String,
    val primaryIp: String,
    val sshPort: Int,
    val sshUser: String,
    val osLabel: String,
    val hostType: HostType,
    val parentHostOrMac: String,
    val authType: AuthType,
    val authKeyId: String?,
    val primaryViewerUri: String,
    val activeAddressIndex: Int,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val passwordUpdatedAt: Long = 0L
)
