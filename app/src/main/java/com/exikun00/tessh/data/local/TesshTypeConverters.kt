package com.exikun00.tessh.data.local

import androidx.room.TypeConverter
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.sync.SyncEntityType

class TesshTypeConverters {

    @TypeConverter
    fun fromHostType(value: HostType): String = value.name

    @TypeConverter
    fun toHostType(value: String): HostType =
        HostType.entries.firstOrNull { it.name == value } ?: HostType.PHYSICAL_SERVER

    @TypeConverter
    fun fromAuthType(value: AuthType): String = value.name

    @TypeConverter
    fun toAuthType(value: String): AuthType =
        AuthType.entries.firstOrNull { it.name == value } ?: AuthType.PROMPT

    @TypeConverter
    fun fromSshKeyAlgorithm(value: SshKeyAlgorithm): String = value.name

    @TypeConverter
    fun toSshKeyAlgorithm(value: String): SshKeyAlgorithm =
        SshKeyAlgorithm.entries.firstOrNull { it.name == value } ?: SshKeyAlgorithm.ED25519

    @TypeConverter
    fun fromSyncEntityType(value: SyncEntityType): String = value.name

    @TypeConverter
    fun toSyncEntityType(value: String): SyncEntityType =
        SyncEntityType.entries.firstOrNull { it.name == value } ?: SyncEntityType.HOST
}
