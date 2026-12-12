package com.exikun00.tessh.data.mapper

import com.exikun00.tessh.data.local.entity.AlternativeAddressEntity
import com.exikun00.tessh.data.local.entity.CommandSnippetEntity
import com.exikun00.tessh.data.local.entity.HostEntity
import com.exikun00.tessh.data.local.entity.KnownHostEntity
import com.exikun00.tessh.data.local.entity.SshKeyEntity
import com.exikun00.tessh.data.local.relation.HostWithAddresses
import com.exikun00.tessh.domain.model.AlternativeAddress
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.SshKeyRecord

fun HostWithAddresses.toDomain(): HostConfig = HostConfig(
    id = host.id,
    name = host.name,
    primaryIp = host.primaryIp,
    sshPort = host.sshPort,
    sshUser = host.sshUser,
    osLabel = host.osLabel,
    hostType = host.hostType,
    parentHostOrMac = host.parentHostOrMac,
    authType = host.authType,
    authKeyId = host.authKeyId,
    primaryViewerUri = host.primaryViewerUri,
    alternativeAddresses = alternativeAddresses
        .sortedBy { it.sortOrder }
        .map { it.toDomain() },
    activeAddressIndex = host.activeAddressIndex
)

fun AlternativeAddressEntity.toDomain(): AlternativeAddress = AlternativeAddress(
    id = id,
    label = label,
    ip = ip,
    viewerUri = viewerUri
)

fun HostConfig.toEntity(
    createdAt: Long,
    updatedAt: Long = createdAt,
    passwordUpdatedAt: Long = 0L
): HostEntity = HostEntity(
    id = id,
    name = name,
    primaryIp = primaryIp,
    sshPort = sshPort,
    sshUser = sshUser,
    osLabel = osLabel,
    hostType = hostType,
    parentHostOrMac = parentHostOrMac,
    authType = authType,
    authKeyId = authKeyId,
    primaryViewerUri = primaryViewerUri,
    activeAddressIndex = activeAddressIndex,
    createdAt = createdAt,
    updatedAt = updatedAt,
    passwordUpdatedAt = passwordUpdatedAt
)

fun HostConfig.toAlternativeAddressEntities(): List<AlternativeAddressEntity> =
    alternativeAddresses.mapIndexed { index, alt ->
        AlternativeAddressEntity(
            id = alt.id,
            hostId = id,
            label = alt.label,
            ip = alt.ip,
            viewerUri = alt.viewerUri,
            sortOrder = index
        )
    }

fun CommandSnippetEntity.toDomain(): CommandSnippet = CommandSnippet(
    id = id,
    label = label,
    command = command
)

fun SshKeyEntity.toDomain(): SshKeyRecord = SshKeyRecord(
    id = id,
    name = name,
    algorithm = algorithm,
    publicKeyOpenSsh = publicKeyOpenSsh,
    fingerprintSha256 = fingerprintSha256
)

fun SshKeyRecord.toEntity(
    encryptedPrivateKeyAlias: String,
    createdAt: Long,
    updatedAt: Long = createdAt
): SshKeyEntity = SshKeyEntity(
    id = id,
    name = name,
    algorithm = algorithm,
    publicKeyOpenSsh = publicKeyOpenSsh,
    fingerprintSha256 = fingerprintSha256,
    encryptedPrivateKeyAlias = encryptedPrivateKeyAlias,
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun KnownHostEntity.toDomain(): KnownHost = KnownHost(
    hostAndPort = hostAndPort,
    keyType = keyType,
    fingerprintSha256 = fingerprintSha256,
    trustedAt = trustedAt
)

fun KnownHost.toEntity(): KnownHostEntity = KnownHostEntity(
    hostAndPort = hostAndPort,
    keyType = keyType,
    fingerprintSha256 = fingerprintSha256,
    trustedAt = trustedAt
)
