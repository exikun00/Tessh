package com.exikun00.tessh.data.sync

import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.data.local.dao.HostDao
import com.exikun00.tessh.data.local.dao.KnownHostDao
import com.exikun00.tessh.data.local.dao.SnippetDao
import com.exikun00.tessh.data.local.dao.SshKeyDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.sync.SyncAlternativeAddressRecord
import com.exikun00.tessh.domain.sync.SyncAppSettingsRecord
import com.exikun00.tessh.domain.sync.SyncCategory
import com.exikun00.tessh.domain.sync.SyncDeviceIdentity
import com.exikun00.tessh.domain.sync.SyncHostRecord
import com.exikun00.tessh.domain.sync.SyncKnownHostRecord
import com.exikun00.tessh.domain.sync.SyncSnapshot
import com.exikun00.tessh.domain.sync.SyncSnippetRecord
import com.exikun00.tessh.domain.sync.SyncSshKeyRecord
import com.exikun00.tessh.domain.sync.SyncTombstoneRecord
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

interface SyncSnapshotProvider {
    suspend fun buildSnapshot(
        identity: SyncDeviceIdentity,
        categories: Set<SyncCategory>
    ): SyncSnapshot
}

@Singleton
class SyncSnapshotBuilder @Inject constructor(
    private val hostDao: HostDao,
    private val sshKeyDao: SshKeyDao,
    private val snippetDao: SnippetDao,
    private val knownHostDao: KnownHostDao,
    private val syncDao: SyncDao,
    private val secureVault: SecureVault,
    private val settingsRepository: SettingsRepository
) : SyncSnapshotProvider {

    override suspend fun buildSnapshot(
        identity: SyncDeviceIdentity,
        categories: Set<SyncCategory>
    ): SyncSnapshot {
        val includeHosts = SyncCategory.HOSTS in categories
        val includePasswords = SyncCategory.PASSWORDS in categories
        val includeSshKeys = SyncCategory.SSH_KEYS in categories
        val includeSnippets = SyncCategory.SNIPPETS in categories
        val includeKnownHosts = SyncCategory.KNOWN_HOSTS in categories
        val includeSettings = SyncCategory.SETTINGS in categories

        val hosts = if (includeHosts || includePasswords) {
            hostDao.getAllHostsWithAddresses().map { relation ->
                val host = relation.host
                val passwordB64 = if (includePasswords && host.authType == AuthType.PASSWORD) {
                    encodeHostPassword(host.id)
                } else {
                    null
                }
                SyncHostRecord(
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
                    alternativeAddresses = relation.alternativeAddresses
                        .sortedBy { it.sortOrder }
                        .map {
                            SyncAlternativeAddressRecord(
                                id = it.id,
                                label = it.label,
                                ip = it.ip,
                                viewerUri = it.viewerUri
                            )
                        },
                    activeAddressIndex = host.activeAddressIndex,
                    createdAt = host.createdAt,
                    updatedAt = host.updatedAt,
                    passwordUpdatedAt = host.passwordUpdatedAt,
                    passwordBase64 = passwordB64
                )
            }
        } else {
            emptyList()
        }

        val sshKeys = if (includeSshKeys) {
            sshKeyDao.getAllKeys().map { entity ->
                val privBytes = secureVault.getPrivateKey(entity.encryptedPrivateKeyAlias)
                val privB64 = if (privBytes != null) {
                    try {
                        SyncCrypto.toBase64(privBytes)
                    } finally {
                        privBytes.fill(0)
                    }
                } else {
                    null
                }
                SyncSshKeyRecord(
                    id = entity.id,
                    name = entity.name,
                    algorithm = entity.algorithm,
                    publicKeyOpenSsh = entity.publicKeyOpenSsh,
                    fingerprintSha256 = entity.fingerprintSha256,
                    createdAt = entity.createdAt,
                    updatedAt = entity.updatedAt,
                    privateKeyBase64 = privB64
                )
            }
        } else {
            emptyList()
        }

        val snippets = if (includeSnippets) {
            snippetDao.getAllSnippets().map { entity ->
                SyncSnippetRecord(
                    id = entity.id,
                    label = entity.label,
                    command = entity.command,
                    sortOrder = entity.sortOrder,
                    updatedAt = entity.updatedAt
                )
            }
        } else {
            emptyList()
        }

        val knownHosts = if (includeKnownHosts) {
            knownHostDao.getAllKnownHosts().map { entity ->
                SyncKnownHostRecord(
                    hostAndPort = entity.hostAndPort,
                    keyType = entity.keyType,
                    fingerprintSha256 = entity.fingerprintSha256,
                    trustedAt = entity.trustedAt
                )
            }
        } else {
            emptyList()
        }

        val settings = if (includeSettings) {
            SyncAppSettingsRecord.fromDomain(settingsRepository.getSettings())
        } else {
            null
        }

        val tombstones = syncDao.getAllTombstones().map {
            SyncTombstoneRecord(
                entityType = it.entityType,
                entityId = it.entityId,
                displayName = it.displayName,
                deletedAt = it.deletedAt
            )
        }

        return SyncSnapshot(
            deviceId = identity.deviceId,
            deviceName = identity.deviceName,
            capturedAt = System.currentTimeMillis(),
            categories = categories,
            hosts = hosts,
            sshKeys = sshKeys,
            snippets = snippets,
            knownHosts = knownHosts,
            settings = settings,
            tombstones = tombstones
        )
    }

    private suspend fun encodeHostPassword(hostId: String): String? {
        val chars = secureVault.getHostPassword(hostId) ?: return null
        val byteBuffer = StandardCharsets.UTF_8.encode(CharBuffer.wrap(chars))
        val bytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(bytes)
        return try {
            SyncCrypto.toBase64(bytes)
        } finally {
            chars.fill('\u0000')
            bytes.fill(0)
            if (byteBuffer.hasArray()) {
                byteBuffer.array().fill(0)
            }
        }
    }
}
