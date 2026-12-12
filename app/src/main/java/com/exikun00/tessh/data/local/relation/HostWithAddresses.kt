package com.exikun00.tessh.data.local.relation

import androidx.room.Embedded
import androidx.room.Relation
import com.exikun00.tessh.data.local.entity.AlternativeAddressEntity
import com.exikun00.tessh.data.local.entity.HostEntity

data class HostWithAddresses(
    @Embedded val host: HostEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "hostId"
    )
    val alternativeAddresses: List<AlternativeAddressEntity>
)
