package com.exikun00.tessh.data.sync

import androidx.room.withTransaction
import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.data.local.TesshDatabase
import com.exikun00.tessh.data.local.dao.HostDao
import com.exikun00.tessh.data.local.dao.KnownHostDao
import com.exikun00.tessh.data.local.dao.SnippetDao
import com.exikun00.tessh.data.local.dao.SshKeyDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.local.entity.AlternativeAddressEntity
import com.exikun00.tessh.data.local.entity.CommandSnippetEntity
import com.exikun00.tessh.data.local.entity.HostEntity
import com.exikun00.tessh.data.local.entity.KnownHostEntity
import com.exikun00.tessh.data.local.entity.SshKeyEntity
import com.exikun00.tessh.data.local.entity.SyncPeerEntity
import com.exikun00.tessh.data.local.entity.SyncTombstoneEntity
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.sync.SyncCategory
import com.exikun00.tessh.domain.sync.SyncMergePlan
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

interface SyncTransactionRunner {
    suspend fun <T> runInTransaction(block: suspend () -> T): T
}

@Singleton
class RoomSyncTransactionRunner @Inject constructor(
    private val database: TesshDatabase
) : SyncTransactionRunner {
    override suspend fun <T> runInTransaction(block: suspend () -> T): T =
        database.withTransaction(block)
}

interface BiometricCapabilityChecker {
    fun isDeviceBiometricAvailable(): Boolean
}

data class SyncApplyResult(
    val appliedAt: Long,
    val biometricSettingAdjusted: Boolean
)

interface SyncPlanApplier {
    suspend fun applyPlan(
        plan: SyncMergePlan,
        peerDeviceId: String,
        peerDeviceName: String
    ): SyncApplyResult
}

@Singleton
class SyncMergeApplier @Inject constructor(
    private val transactionRunner: SyncTransactionRunner,
    private val hostDao: HostDao,
    private val sshKeyDao: SshKeyDao,
    private val snippetDao: SnippetDao,
    private val knownHostDao: KnownHostDao,
    private val syncDao: SyncDao,
    private val secureVault: SecureVault,
    private val settingsRepository: SettingsRepository,
    private val biometricChecker: BiometricCapabilityChecker
) : SyncPlanApplier {

    override suspend fun applyPlan(
        plan: SyncMergePlan,
        peerDeviceId: String,
        peerDeviceName: String
    ): SyncApplyResult {
        val now = System.currentTimeMillis()
        val includeHosts = SyncCategory.HOSTS in plan.categories
        val includePasswords = plan.includePasswords && SyncCategory.PASSWORDS in plan.categories
        val includeSshKeys = SyncCategory.SSH_KEYS in plan.categories
        val includeSnippets = SyncCategory.SNIPPETS in plan.categories
        val includeKnownHosts = SyncCategory.KNOWN_HOSTS in plan.categories
        val includeSettings = SyncCategory.SETTINGS in plan.categories

        // Track newly created vault entries for rollback if DB transaction fails
        val newlyStoredPasswordHostIds = mutableListOf<String>()
        val newlyStoredKeyAliases = mutableListOf<String>()

        // Capture existing private key aliases for keys scheduled to be deleted
        val aliasesToDeleteAfterCommit = mutableListOf<String>()
        if (includeSshKeys) {
            for (keyId in plan.sshKeyIdsToDelete) {
                sshKeyDao.getPrivateKeyAlias(keyId)?.let { aliasesToDeleteAfterCommit += it }
            }
        }

        // Capture existing passwords so we can restore them on rollback if overwritten
        val previousPasswords = mutableMapOf<String, CharArray>()
        val hostIdsToDeletePasswordAfterCommit = mutableSetOf<String>()

        try {
            // Stage 1: Write new/updated secrets into SecureVault BEFORE DB commit
            if (includeSshKeys) {
                for (key in plan.sshKeysToUpsert) {
                    val b64 = key.privateKeyBase64 ?: continue
                    val existingAlias = sshKeyDao.getPrivateKeyAlias(key.id)
                    val targetAlias = existingAlias ?: "ssh_key_${key.id}"
                    val rawBytes = SyncCrypto.fromBase64(b64)
                    try {
                        val hadExisting = secureVault.getPrivateKey(targetAlias)?.also { it.fill(0) } != null
                        secureVault.storePrivateKey(targetAlias, rawBytes)
                        if (!hadExisting) {
                            newlyStoredKeyAliases += targetAlias
                        }
                    } finally {
                        rawBytes.fill(0)
                    }
                }
            }

            if (includePasswords) {
                for (host in plan.hostsToUpsert) {
                    if (host.authType == AuthType.PASSWORD && !host.passwordBase64.isNullOrBlank()) {
                        val existing = secureVault.getHostPassword(host.id)
                        if (existing != null) {
                            previousPasswords[host.id] = existing
                        } else {
                            newlyStoredPasswordHostIds += host.id
                        }
                        val decodedChars = decodePasswordBase64(host.passwordBase64)
                        try {
                            secureVault.storeHostPassword(host.id, decodedChars)
                        } finally {
                            decodedChars.fill('\u0000')
                        }
                    } else if (host.authType != AuthType.PASSWORD && includeHosts) {
                        hostIdsToDeletePasswordAfterCommit += host.id
                    }
                }
                if (includeHosts) {
                    hostIdsToDeletePasswordAfterCommit += plan.hostIdsToDelete
                }
            }

            // Stage 2: Execute all Room writes atomically in a single transaction
            transactionRunner.runInTransaction {
                if (includeSshKeys) {
                    for (key in plan.sshKeysToUpsert) {
                        val alias = sshKeyDao.getPrivateKeyAlias(key.id) ?: "ssh_key_${key.id}"
                        sshKeyDao.upsertKey(
                            SshKeyEntity(
                                id = key.id,
                                name = key.name,
                                algorithm = key.algorithm,
                                publicKeyOpenSsh = key.publicKeyOpenSsh,
                                fingerprintSha256 = key.fingerprintSha256,
                                encryptedPrivateKeyAlias = alias,
                                createdAt = key.createdAt.takeIf { it > 0L } ?: now,
                                updatedAt = key.updatedAt.takeIf { it > 0L } ?: now
                            )
                        )
                    }
                    for (keyId in plan.sshKeyIdsToDelete) {
                        sshKeyDao.deleteKey(keyId)
                    }
                }

                if (includeHosts || includePasswords) {
                    for (host in plan.hostsToUpsert) {
                        val existing = hostDao.getHostWithAddresses(host.id)?.host
                        if (!includeHosts && existing == null) {
                            // Passwords-only sync must not create hosts that weren't selected
                            continue
                        }
                        if (!includeHosts && existing != null) {
                            // Only update password timestamp on existing host
                            if (host.authType == AuthType.PASSWORD && !host.passwordBase64.isNullOrBlank()) {
                                hostDao.updatePasswordTimestamp(
                                    hostId = host.id,
                                    passwordUpdatedAt = host.passwordUpdatedAt.takeIf { it > 0L } ?: now,
                                    updatedAt = now
                                )
                            }
                            continue
                        }

                        val safeIndex = if (host.activeAddressIndex in host.alternativeAddresses.indices) {
                            host.activeAddressIndex
                        } else {
                            -1
                        }
                        val preservedPwdTs = if (includePasswords) {
                            host.passwordUpdatedAt
                        } else {
                            existing?.passwordUpdatedAt ?: 0L
                        }
                        val hostEntity = HostEntity(
                            id = host.id,
                            name = host.name,
                            primaryIp = host.primaryIp,
                            sshPort = host.sshPort,
                            sshUser = host.sshUser,
                            osLabel = host.osLabel,
                            hostType = host.hostType,
                            parentHostOrMac = host.parentHostOrMac,
                            authType = host.authType,
                            authKeyId = if (host.authType == AuthType.KEY) host.authKeyId else null,
                            primaryViewerUri = host.primaryViewerUri,
                            activeAddressIndex = safeIndex,
                            createdAt = host.createdAt.takeIf { it > 0L } ?: existing?.createdAt ?: now,
                            updatedAt = host.updatedAt.takeIf { it > 0L } ?: now,
                            passwordUpdatedAt = preservedPwdTs
                        )
                        val altEntities = host.alternativeAddresses.mapIndexed { idx, alt ->
                            AlternativeAddressEntity(
                                id = alt.id,
                                hostId = host.id,
                                label = alt.label,
                                ip = alt.ip,
                                viewerUri = alt.viewerUri,
                                sortOrder = idx
                            )
                        }
                        hostDao.upsertHostWithAddresses(hostEntity, altEntities)
                    }

                    if (includeHosts) {
                        for (hostId in plan.hostIdsToDelete) {
                            hostDao.deleteHostById(hostId)
                        }
                    }
                }

                if (includeSnippets) {
                    for (snippet in plan.snippetsToUpsert) {
                        snippetDao.insertSnippet(
                            CommandSnippetEntity(
                                id = snippet.id,
                                label = snippet.label,
                                command = snippet.command,
                                sortOrder = snippet.sortOrder,
                                updatedAt = snippet.updatedAt.takeIf { it > 0L } ?: now
                            )
                        )
                    }
                    for (snippetId in plan.snippetIdsToDelete) {
                        snippetDao.deleteSnippet(snippetId)
                    }
                }

                if (includeKnownHosts) {
                    for (kh in plan.knownHostsToUpsert) {
                        knownHostDao.upsertKnownHost(
                            KnownHostEntity(
                                hostAndPort = kh.hostAndPort,
                                keyType = kh.keyType,
                                fingerprintSha256 = kh.fingerprintSha256,
                                trustedAt = kh.trustedAt
                            )
                        )
                    }
                    for (key in plan.knownHostKeysToDelete) {
                        knownHostDao.deleteKnownHost(key)
                    }
                }

                for (clearKey in plan.tombstonesToClear) {
                    syncDao.deleteTombstone(clearKey.entityType, clearKey.entityId)
                }
                for (tomb in plan.tombstonesToRecord) {
                    syncDao.upsertTombstone(
                        SyncTombstoneEntity(
                            entityType = tomb.entityType,
                            entityId = tomb.entityId,
                            displayName = tomb.displayName,
                            deletedAt = tomb.deletedAt
                        )
                    )
                }

                syncDao.upsertPeer(
                    SyncPeerEntity(
                        peerDeviceId = peerDeviceId,
                        peerDeviceName = peerDeviceName,
                        lastSyncAt = now,
                        lastSyncPlanHash = plan.planHash
                    )
                )
            }

            // Stage 3: Apply settings (with biometric availability safeguard)
            var biometricAdjusted = false
            if (includeSettings && plan.settingsToApply != null) {
                var target = plan.settingsToApply.toDomain()
                if (target.requireBiometricForCredentials && !biometricChecker.isDeviceBiometricAvailable()) {
                    target = target.copy(requireBiometricForCredentials = false)
                    biometricAdjusted = true
                }
                settingsRepository.updateSettings { target }
            }

            // Stage 4: Post-commit vault cleanup (orphaned/deleted secrets)
            for (hostId in hostIdsToDeletePasswordAfterCommit) {
                secureVault.deleteHostPassword(hostId)
            }
            for (alias in aliasesToDeleteAfterCommit) {
                secureVault.deletePrivateKey(alias)
            }

            return SyncApplyResult(
                appliedAt = now,
                biometricSettingAdjusted = biometricAdjusted
            )
        } catch (t: Throwable) {
            // Best-effort rollback of staged SecureVault changes
            for (hostId in newlyStoredPasswordHostIds) {
                runCatching { secureVault.deleteHostPassword(hostId) }
            }
            for ((hostId, oldPwd) in previousPasswords) {
                runCatching { secureVault.storeHostPassword(hostId, oldPwd) }
            }
            for (alias in newlyStoredKeyAliases) {
                runCatching { secureVault.deletePrivateKey(alias) }
            }
            throw t
        } finally {
            previousPasswords.values.forEach { it.fill('\u0000') }
            previousPasswords.clear()
        }
    }

    private fun decodePasswordBase64(encoded: String): CharArray {
        val bytes = SyncCrypto.fromBase64(encoded)
        return try {
            val charBuf = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(bytes))
            val result = CharArray(charBuf.remaining())
            charBuf.get(result)
            if (charBuf.hasArray()) {
                charBuf.array().fill('\u0000')
            }
            result
        } finally {
            bytes.fill(0)
        }
    }
}
