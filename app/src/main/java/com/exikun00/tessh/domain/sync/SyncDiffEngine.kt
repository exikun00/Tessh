package com.exikun00.tessh.domain.sync

import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.core.sync.protocol.SyncProtocol
import com.exikun00.tessh.domain.model.AuthType
import kotlinx.serialization.encodeToString
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class SyncDiffAnalysis(
    val categories: Set<SyncCategory>,
    val includePasswords: Boolean,
    val conflicts: List<SyncConflict>,
    val defaultResolutions: Map<String, SyncResolution>,
    val autoChangesCount: Int
)

@Singleton
class SyncDiffEngine @Inject constructor() {

    fun analyze(
        initiator: SyncSnapshot,
        responder: SyncSnapshot,
        lastSyncAt: Long?
    ): SyncDiffAnalysis {
        val categories = initiator.categories.intersect(responder.categories)
        val includeHosts = SyncCategory.HOSTS in categories
        val includePasswords = SyncCategory.PASSWORDS in categories
        val includeSshKeys = SyncCategory.SSH_KEYS in categories
        val includeSnippets = SyncCategory.SNIPPETS in categories
        val includeKnownHosts = SyncCategory.KNOWN_HOSTS in categories
        val includeSettings = SyncCategory.SETTINGS in categories

        val conflicts = mutableListOf<SyncConflict>()
        val defaults = linkedMapOf<String, SyncResolution>()
        var autoChanges = 0

        val initiatorTombstones = buildTombstoneMap(initiator.tombstones, lastSyncAt)
        val responderTombstones = buildTombstoneMap(responder.tombstones, lastSyncAt)

        // 1. SSH Keys (first so we can remap authKeyId before diffing hosts)
        val keyIdRemap = mutableMapOf<String, String>()
        if (includeSshKeys) {
            val initByFp = initiator.sshKeys.associateBy { it.fingerprintSha256 }
            val respByFp = responder.sshKeys.associateBy { it.fingerprintSha256 }
            val matchedRespFps = mutableSetOf<String>()
            val unmatchedInit = mutableListOf<SyncSshKeyRecord>()

            for (kA in initiator.sshKeys) {
                val kB = respByFp[kA.fingerprintSha256]
                if (kB != null) {
                    matchedRespFps += kB.fingerprintSha256
                    val canonicalId = pickCanonicalId(kA.id, kA.createdAt, kB.id, kB.createdAt)
                    if (kA.id != canonicalId) keyIdRemap[kA.id] = canonicalId
                    if (kB.id != canonicalId) keyIdRemap[kB.id] = canonicalId
                    if (kA.name.trim() != kB.name.trim()) {
                        val cid = "sshkey_name:$canonicalId"
                        conflicts += SyncConflict.SshKeyNameConflict(
                            conflictId = cid,
                            canonicalKeyId = canonicalId,
                            initiatorKey = kA,
                            responderKey = kB
                        )
                        val defaultChoice = if (kB.updatedAt > kA.updatedAt) {
                            NameChoiceMode.USE_RESPONDER
                        } else {
                            NameChoiceMode.USE_INITIATOR
                        }
                        defaults[cid] = SyncResolution.SshKeyNameResolution(
                            conflictId = cid,
                            nameChoice = defaultChoice
                        )
                    } else if (kA.id != kB.id || (kA.privateKeyBase64 == null) != (kB.privateKeyBase64 == null)) {
                        autoChanges++
                    }
                } else {
                    unmatchedInit += kA
                }
            }

            val unmatchedResp = responder.sshKeys.filter { it.fingerprintSha256 !in matchedRespFps }
            val activeInit = mutableListOf<SyncSshKeyRecord>()
            val activeResp = mutableListOf<SyncSshKeyRecord>()

            for (kA in unmatchedInit) {
                val tomb = responderTombstones[SyncTombstoneKey(SyncEntityType.SSH_KEY, kA.id)]
                if (tomb != null) {
                    val cid = "del:sshkey:${kA.id}"
                    conflicts += SyncConflict.DeletionConflict(
                        conflictId = cid,
                        entityType = SyncEntityType.SSH_KEY,
                        entityId = kA.id,
                        displayName = kA.name,
                        deletedBy = SyncSide.RESPONDER,
                        deletedAt = tomb.deletedAt,
                        survivingUpdatedAt = kA.updatedAt
                    )
                    defaults[cid] = SyncResolution.DeletionResolution(cid, DeletionAction.KEEP_ON_BOTH)
                } else {
                    activeInit += kA
                }
            }

            for (kB in unmatchedResp) {
                val tomb = initiatorTombstones[SyncTombstoneKey(SyncEntityType.SSH_KEY, kB.id)]
                if (tomb != null) {
                    val cid = "del:sshkey:${kB.id}"
                    conflicts += SyncConflict.DeletionConflict(
                        conflictId = cid,
                        entityType = SyncEntityType.SSH_KEY,
                        entityId = kB.id,
                        displayName = kB.name,
                        deletedBy = SyncSide.INITIATOR,
                        deletedAt = tomb.deletedAt,
                        survivingUpdatedAt = kB.updatedAt
                    )
                    defaults[cid] = SyncResolution.DeletionResolution(cid, DeletionAction.KEEP_ON_BOTH)
                } else {
                    activeResp += kB
                }
            }

            // Detect name collisions among unmatched keys with different fingerprints
            val respByName = activeResp.groupBy { it.name.trim().lowercase() }
            val collidedRespIds = mutableSetOf<String>()
            for (kA in activeInit) {
                val colliding = respByName[kA.name.trim().lowercase()]?.firstOrNull { it.id !in collidedRespIds }
                if (colliding != null) {
                    collidedRespIds += colliding.id
                    val cid = "sshkey_col:${kA.id}:${colliding.id}"
                    conflicts += SyncConflict.SshKeyNameCollisionConflict(
                        conflictId = cid,
                        initiatorKey = kA,
                        responderKey = colliding
                    )
                    defaults[cid] = SyncResolution.SshKeyNameCollisionResolution(
                        conflictId = cid,
                        action = CollisionAction.RENAME_BOTH,
                        initiatorNewName = "${kA.name} (${initiator.deviceName})",
                        responderNewName = "${colliding.name} (${responder.deviceName})"
                    )
                } else {
                    autoChanges++
                }
            }
            autoChanges += activeResp.count { it.id !in collidedRespIds }
        }

        // 2. Hosts & Passwords
        if (includeHosts || includePasswords) {
            val initHosts = initiator.hosts.map { remapHostKey(it, keyIdRemap) }
            val respHosts = responder.hosts.map { remapHostKey(it, keyIdRemap) }

            val matchedPairs = matchHosts(initHosts, respHosts)
            for (pair in matchedPairs.matched) {
                val diffs = diffHostFields(pair.initiator, pair.responder, includeHosts, includePasswords)
                if (diffs.isNotEmpty()) {
                    val cid = "host_match:${pair.canonicalId}"
                    conflicts += SyncConflict.HostMatchConflict(
                        conflictId = cid,
                        canonicalHostId = pair.canonicalId,
                        initiatorHost = pair.initiator,
                        responderHost = pair.responder,
                        differingFields = diffs,
                        matchedByNaturalKey = pair.matchedByNaturalKey
                    )
                    defaults[cid] = buildDefaultHostMatchResolution(cid, pair.initiator, pair.responder, diffs)
                } else if (pair.initiator.id != pair.responder.id && includeHosts) {
                    autoChanges++
                }
            }

            if (includeHosts) {
                val activeInitHosts = mutableListOf<SyncHostRecord>()
                val activeRespHosts = mutableListOf<SyncHostRecord>()

                for (hA in matchedPairs.unmatchedInitiator) {
                    val tomb = responderTombstones[SyncTombstoneKey(SyncEntityType.HOST, hA.id)]
                    if (tomb != null) {
                        val cid = "del:host:${hA.id}"
                        conflicts += SyncConflict.DeletionConflict(
                            conflictId = cid,
                            entityType = SyncEntityType.HOST,
                            entityId = hA.id,
                            displayName = "${hA.name} (${hA.primaryIp})",
                            deletedBy = SyncSide.RESPONDER,
                            deletedAt = tomb.deletedAt,
                            survivingUpdatedAt = hA.updatedAt
                        )
                        defaults[cid] = SyncResolution.DeletionResolution(cid, DeletionAction.KEEP_ON_BOTH)
                    } else {
                        activeInitHosts += hA
                    }
                }

                for (hB in matchedPairs.unmatchedResponder) {
                    val tomb = initiatorTombstones[SyncTombstoneKey(SyncEntityType.HOST, hB.id)]
                    if (tomb != null) {
                        val cid = "del:host:${hB.id}"
                        conflicts += SyncConflict.DeletionConflict(
                            conflictId = cid,
                            entityType = SyncEntityType.HOST,
                            entityId = hB.id,
                            displayName = "${hB.name} (${hB.primaryIp})",
                            deletedBy = SyncSide.INITIATOR,
                            deletedAt = tomb.deletedAt,
                            survivingUpdatedAt = hB.updatedAt
                        )
                        defaults[cid] = SyncResolution.DeletionResolution(cid, DeletionAction.KEEP_ON_BOTH)
                    } else {
                        activeRespHosts += hB
                    }
                }

                // Name collisions across distinct (ip, port, user) hosts
                val respByName = activeRespHosts.groupBy { it.name.trim().lowercase() }
                val collidedRespIds = mutableSetOf<String>()
                for (hA in activeInitHosts) {
                    val colliding = respByName[hA.name.trim().lowercase()]?.firstOrNull { it.id !in collidedRespIds }
                    if (colliding != null) {
                        collidedRespIds += colliding.id
                        val cid = "host_col:${hA.id}:${colliding.id}"
                        conflicts += SyncConflict.HostNameCollisionConflict(
                            conflictId = cid,
                            initiatorHost = hA,
                            responderHost = colliding
                        )
                        defaults[cid] = SyncResolution.HostNameCollisionResolution(
                            conflictId = cid,
                            action = CollisionAction.RENAME_BOTH,
                            initiatorNewName = "${hA.name} (${initiator.deviceName})",
                            responderNewName = "${colliding.name} (${responder.deviceName})"
                        )
                    } else {
                        autoChanges++
                    }
                }
                autoChanges += activeRespHosts.count { it.id !in collidedRespIds }
            }
        }

        // 3. Snippets
        if (includeSnippets) {
            val matched = matchSnippets(initiator.snippets, responder.snippets)
            for ((sA, sB) in matched.matched) {
                val canonicalId = if (sA.id == sB.id) sA.id else pickCanonicalId(sA.id, sA.updatedAt, sB.id, sB.updatedAt)
                if (sA.label.trim() != sB.label.trim() || sA.command.trim() != sB.command.trim()) {
                    val cid = "snippet:$canonicalId"
                    conflicts += SyncConflict.SnippetConflict(
                        conflictId = cid,
                        canonicalSnippetId = canonicalId,
                        initiatorSnippet = sA,
                        responderSnippet = sB
                    )
                    val defaultAction = if (sB.updatedAt > sA.updatedAt) {
                        SnippetAction.USE_RESPONDER
                    } else {
                        SnippetAction.USE_INITIATOR
                    }
                    defaults[cid] = SyncResolution.SnippetResolution(
                        conflictId = cid,
                        action = defaultAction,
                        initiatorNewLabel = "${sA.label} (${initiator.deviceName})",
                        responderNewLabel = "${sB.label} (${responder.deviceName})"
                    )
                } else if (sA.id != sB.id) {
                    autoChanges++
                }
            }

            for (sA in matched.unmatchedInitiator) {
                val tomb = responderTombstones[SyncTombstoneKey(SyncEntityType.SNIPPET, sA.id)]
                if (tomb != null) {
                    val cid = "del:snippet:${sA.id}"
                    conflicts += SyncConflict.DeletionConflict(
                        conflictId = cid,
                        entityType = SyncEntityType.SNIPPET,
                        entityId = sA.id,
                        displayName = sA.label,
                        deletedBy = SyncSide.RESPONDER,
                        deletedAt = tomb.deletedAt,
                        survivingUpdatedAt = sA.updatedAt
                    )
                    defaults[cid] = SyncResolution.DeletionResolution(cid, DeletionAction.KEEP_ON_BOTH)
                } else {
                    autoChanges++
                }
            }

            for (sB in matched.unmatchedResponder) {
                val tomb = initiatorTombstones[SyncTombstoneKey(SyncEntityType.SNIPPET, sB.id)]
                if (tomb != null) {
                    val cid = "del:snippet:${sB.id}"
                    conflicts += SyncConflict.DeletionConflict(
                        conflictId = cid,
                        entityType = SyncEntityType.SNIPPET,
                        entityId = sB.id,
                        displayName = sB.label,
                        deletedBy = SyncSide.INITIATOR,
                        deletedAt = tomb.deletedAt,
                        survivingUpdatedAt = sB.updatedAt
                    )
                    defaults[cid] = SyncResolution.DeletionResolution(cid, DeletionAction.KEEP_ON_BOTH)
                } else {
                    autoChanges++
                }
            }
        }

        // 4. Known Hosts (TOFU)
        if (includeKnownHosts) {
            val respByHost = responder.knownHosts.associateBy { it.hostAndPort }
            val matchedKeys = mutableSetOf<String>()
            for (kA in initiator.knownHosts) {
                val kB = respByHost[kA.hostAndPort]
                if (kB != null) {
                    matchedKeys += kA.hostAndPort
                    if (kA.fingerprintSha256 != kB.fingerprintSha256 || kA.keyType != kB.keyType) {
                        val cid = "known_host:${kA.hostAndPort}"
                        conflicts += SyncConflict.KnownHostConflict(
                            conflictId = cid,
                            hostAndPort = kA.hostAndPort,
                            initiatorKnownHost = kA,
                            responderKnownHost = kB
                        )
                        val defaultSide = if (kB.trustedAt > kA.trustedAt) SyncSide.RESPONDER else SyncSide.INITIATOR
                        defaults[cid] = SyncResolution.KnownHostResolution(cid, defaultSide)
                    }
                } else {
                    val tomb = responderTombstones[SyncTombstoneKey(SyncEntityType.KNOWN_HOST, kA.hostAndPort)]
                    if (tomb != null) {
                        val cid = "del:known_host:${kA.hostAndPort}"
                        conflicts += SyncConflict.DeletionConflict(
                            conflictId = cid,
                            entityType = SyncEntityType.KNOWN_HOST,
                            entityId = kA.hostAndPort,
                            displayName = kA.hostAndPort,
                            deletedBy = SyncSide.RESPONDER,
                            deletedAt = tomb.deletedAt,
                            survivingUpdatedAt = kA.trustedAt
                        )
                        defaults[cid] = SyncResolution.DeletionResolution(cid, DeletionAction.KEEP_ON_BOTH)
                    } else {
                        autoChanges++
                    }
                }
            }

            for (kB in responder.knownHosts) {
                if (kB.hostAndPort in matchedKeys) continue
                val tomb = initiatorTombstones[SyncTombstoneKey(SyncEntityType.KNOWN_HOST, kB.hostAndPort)]
                if (tomb != null) {
                    val cid = "del:known_host:${kB.hostAndPort}"
                    conflicts += SyncConflict.DeletionConflict(
                        conflictId = cid,
                        entityType = SyncEntityType.KNOWN_HOST,
                        entityId = kB.hostAndPort,
                        displayName = kB.hostAndPort,
                        deletedBy = SyncSide.INITIATOR,
                        deletedAt = tomb.deletedAt,
                        survivingUpdatedAt = kB.trustedAt
                    )
                    defaults[cid] = SyncResolution.DeletionResolution(cid, DeletionAction.KEEP_ON_BOTH)
                } else {
                    autoChanges++
                }
            }
        }

        // 5. Settings
        if (includeSettings && initiator.settings != null && responder.settings != null) {
            val diffs = diffSettings(initiator.settings, responder.settings)
            if (diffs.isNotEmpty()) {
                val cid = SETTINGS_CONFLICT_ID
                conflicts += SyncConflict.SettingsConflict(conflictId = cid, diffs = diffs)
                defaults[cid] = SyncResolution.SettingsResolution(
                    conflictId = cid,
                    fieldChoices = diffs.associate { it.key to SyncSide.INITIATOR }
                )
            }
        }

        return SyncDiffAnalysis(
            categories = categories,
            includePasswords = includePasswords,
            conflicts = conflicts,
            defaultResolutions = defaults,
            autoChangesCount = autoChanges
        )
    }

    fun buildMergePlan(
        initiator: SyncSnapshot,
        responder: SyncSnapshot,
        analysis: SyncDiffAnalysis,
        resolutions: Map<String, SyncResolution>,
        nowMillis: Long = System.currentTimeMillis()
    ): SyncMergePlan {
        val effectiveResolutions = analysis.defaultResolutions + resolutions
        val categories = analysis.categories
        val includeHosts = SyncCategory.HOSTS in categories
        val includePasswords = SyncCategory.PASSWORDS in categories
        val includeSshKeys = SyncCategory.SSH_KEYS in categories
        val includeSnippets = SyncCategory.SNIPPETS in categories
        val includeKnownHosts = SyncCategory.KNOWN_HOSTS in categories
        val includeSettings = SyncCategory.SETTINGS in categories

        val sshKeysToUpsert = linkedMapOf<String, SyncSshKeyRecord>()
        val sshKeyIdsToDelete = linkedSetOf<String>()
        val hostsToUpsert = linkedMapOf<String, SyncHostRecord>()
        val hostIdsToDelete = linkedSetOf<String>()
        val snippetsToUpsert = linkedMapOf<String, SyncSnippetRecord>()
        val snippetIdsToDelete = linkedSetOf<String>()
        val knownHostsToUpsert = linkedMapOf<String, SyncKnownHostRecord>()
        val knownHostKeysToDelete = linkedSetOf<String>()
        val tombstonesToClear = linkedSetOf<SyncTombstoneKey>()
        val tombstonesToRecord = linkedMapOf<SyncTombstoneKey, SyncTombstoneRecord>()
        val summaryItems = mutableListOf<SyncPlanSummaryItem>()

        val deletionResolutions = effectiveResolutions.values
            .filterIsInstance<SyncResolution.DeletionResolution>()
            .associateBy { it.conflictId }

        val keyIdRemap = mutableMapOf<String, String>()
        val renamedHostNames = mutableMapOf<String, String>() // oldNameLower -> newName

        // 1. Resolve SSH Keys
        if (includeSshKeys) {
            val initByFp = initiator.sshKeys.associateBy { it.fingerprintSha256 }
            val respByFp = responder.sshKeys.associateBy { it.fingerprintSha256 }
            val matchedRespFps = mutableSetOf<String>()
            val unmatchedInit = mutableListOf<SyncSshKeyRecord>()

            for (kA in initiator.sshKeys) {
                val kB = respByFp[kA.fingerprintSha256]
                if (kB != null) {
                    matchedRespFps += kB.fingerprintSha256
                    val canonicalId = pickCanonicalId(kA.id, kA.createdAt, kB.id, kB.createdAt)
                    if (kA.id != canonicalId) {
                        keyIdRemap[kA.id] = canonicalId
                        sshKeyIdsToDelete += kA.id
                    }
                    if (kB.id != canonicalId) {
                        keyIdRemap[kB.id] = canonicalId
                        sshKeyIdsToDelete += kB.id
                    }
                    val privateKey = kA.privateKeyBase64 ?: kB.privateKeyBase64
                    val cid = "sshkey_name:$canonicalId"
                    val res = effectiveResolutions[cid] as? SyncResolution.SshKeyNameResolution
                    val chosenName = when (res?.nameChoice) {
                        NameChoiceMode.USE_RESPONDER -> kB.name
                        NameChoiceMode.CUSTOM_RENAME -> res.customName.trim().ifBlank { kA.name }
                        else -> kA.name
                    }
                    val mergedKey = kA.copy(
                        id = canonicalId,
                        name = chosenName,
                        createdAt = minNonZero(kA.createdAt, kB.createdAt),
                        updatedAt = maxOf(kA.updatedAt, kB.updatedAt, nowMillis),
                        privateKeyBase64 = privateKey
                    )
                    sshKeysToUpsert[canonicalId] = mergedKey
                    tombstonesToClear += SyncTombstoneKey(SyncEntityType.SSH_KEY, canonicalId)
                    if (kA.name.trim() != kB.name.trim()) {
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.RENAMED,
                            category = SyncCategory.SSH_KEYS,
                            title = chosenName,
                            detail = "Clave SSH unificada (${kA.algorithm.label})"
                        )
                    }
                } else {
                    unmatchedInit += kA
                }
            }

            val unmatchedResp = responder.sshKeys.filter { it.fingerprintSha256 !in matchedRespFps }
            val collisionConflicts = analysis.conflicts.filterIsInstance<SyncConflict.SshKeyNameCollisionConflict>()
            val handledInitIds = mutableSetOf<String>()
            val handledRespIds = mutableSetOf<String>()

            for (col in collisionConflicts) {
                handledInitIds += col.initiatorKey.id
                handledRespIds += col.responderKey.id
                val res = effectiveResolutions[col.conflictId] as? SyncResolution.SshKeyNameCollisionResolution
                    ?: SyncResolution.SshKeyNameCollisionResolution(col.conflictId)
                when (res.action) {
                    CollisionAction.REPLACE_WITH_INITIATOR -> {
                        sshKeysToUpsert[col.initiatorKey.id] = col.initiatorKey
                        sshKeyIdsToDelete += col.responderKey.id
                        keyIdRemap[col.responderKey.id] = col.initiatorKey.id
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.UPDATED,
                            category = SyncCategory.SSH_KEYS,
                            title = col.initiatorKey.name,
                            detail = "Clave reemplazada por versión de ${initiator.deviceName}"
                        )
                    }
                    CollisionAction.REPLACE_WITH_RESPONDER -> {
                        sshKeysToUpsert[col.responderKey.id] = col.responderKey
                        sshKeyIdsToDelete += col.initiatorKey.id
                        keyIdRemap[col.initiatorKey.id] = col.responderKey.id
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.UPDATED,
                            category = SyncCategory.SSH_KEYS,
                            title = col.responderKey.name,
                            detail = "Clave reemplazada por versión de ${responder.deviceName}"
                        )
                    }
                    CollisionAction.RENAME_BOTH -> {
                        val nameA = res.initiatorNewName.trim().ifBlank { "${col.initiatorKey.name} (${initiator.deviceName})" }
                        val nameB = res.responderNewName.trim().ifBlank { "${col.responderKey.name} (${responder.deviceName})" }
                        sshKeysToUpsert[col.initiatorKey.id] = col.initiatorKey.copy(name = nameA, updatedAt = nowMillis)
                        sshKeysToUpsert[col.responderKey.id] = col.responderKey.copy(name = nameB, updatedAt = nowMillis)
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.RENAMED,
                            category = SyncCategory.SSH_KEYS,
                            title = "$nameA / $nameB",
                            detail = "Claves SSH renombradas en ambos dispositivos"
                        )
                    }
                }
            }

            for (kA in unmatchedInit) {
                if (kA.id in handledInitIds) continue
                val delRes = deletionResolutions["del:sshkey:${kA.id}"]
                if (delRes?.action == DeletionAction.DELETE_ON_BOTH) {
                    sshKeyIdsToDelete += kA.id
                    val tomb = SyncTombstoneRecord(SyncEntityType.SSH_KEY, kA.id, kA.name, nowMillis)
                    tombstonesToRecord[tomb.key()] = tomb
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.DELETED,
                        category = SyncCategory.SSH_KEYS,
                        title = kA.name,
                        detail = "Clave SSH eliminada en ambos dispositivos"
                    )
                } else {
                    sshKeysToUpsert[kA.id] = kA
                    tombstonesToClear += SyncTombstoneKey(SyncEntityType.SSH_KEY, kA.id)
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.ADDED,
                        category = SyncCategory.SSH_KEYS,
                        title = kA.name,
                        detail = "Clave ${kA.algorithm.label} copiada a ${responder.deviceName}"
                    )
                }
            }

            for (kB in unmatchedResp) {
                if (kB.id in handledRespIds) continue
                val delRes = deletionResolutions["del:sshkey:${kB.id}"]
                if (delRes?.action == DeletionAction.DELETE_ON_BOTH) {
                    sshKeyIdsToDelete += kB.id
                    val tomb = SyncTombstoneRecord(SyncEntityType.SSH_KEY, kB.id, kB.name, nowMillis)
                    tombstonesToRecord[tomb.key()] = tomb
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.DELETED,
                        category = SyncCategory.SSH_KEYS,
                        title = kB.name,
                        detail = "Clave SSH eliminada en ambos dispositivos"
                    )
                } else {
                    sshKeysToUpsert[kB.id] = kB
                    tombstonesToClear += SyncTombstoneKey(SyncEntityType.SSH_KEY, kB.id)
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.ADDED,
                        category = SyncCategory.SSH_KEYS,
                        title = kB.name,
                        detail = "Clave ${kB.algorithm.label} copiada a ${initiator.deviceName}"
                    )
                }
            }
        }

        // 2. Resolve Hosts & Passwords
        if (includeHosts || includePasswords) {
            val initHosts = initiator.hosts.map { remapHostKey(it, keyIdRemap) }
            val respHosts = responder.hosts.map { remapHostKey(it, keyIdRemap) }
            val matchedPairs = matchHosts(initHosts, respHosts)

            for (pair in matchedPairs.matched) {
                val hA = pair.initiator
                val hB = pair.responder
                val canonicalId = pair.canonicalId
                if (includeHosts) {
                    if (hA.id != canonicalId) hostIdsToDelete += hA.id
                    if (hB.id != canonicalId) hostIdsToDelete += hB.id
                }

                val diffs = diffHostFields(hA, hB, includeHosts, includePasswords)
                val cid = "host_match:$canonicalId"
                val res = effectiveResolutions[cid] as? SyncResolution.HostMatchResolution

                val merged = mergeMatchedHost(
                    canonicalId = canonicalId,
                    hA = hA,
                    hB = hB,
                    includeHosts = includeHosts,
                    includePasswords = includePasswords,
                    resolution = res,
                    nowMillis = nowMillis
                )
                hostsToUpsert[canonicalId] = merged
                tombstonesToClear += SyncTombstoneKey(SyncEntityType.HOST, canonicalId)

                if (hA.name.trim().lowercase() != merged.name.trim().lowercase()) {
                    renamedHostNames[hA.name.trim().lowercase()] = merged.name
                }
                if (hB.name.trim().lowercase() != merged.name.trim().lowercase()) {
                    renamedHostNames[hB.name.trim().lowercase()] = merged.name
                }

                if (diffs.isNotEmpty()) {
                    val labels = diffs.joinToString(", ") { it.label }
                    val kind = if (diffs == listOf(HostFieldKey.NAME)) {
                        SyncSummaryKind.RENAMED
                    } else {
                        SyncSummaryKind.UPDATED
                    }
                    summaryItems += SyncPlanSummaryItem(
                        kind = kind,
                        category = if (diffs == listOf(HostFieldKey.AUTH_AND_PASSWORD) && !includeHosts) {
                            SyncCategory.PASSWORDS
                        } else {
                            SyncCategory.HOSTS
                        },
                        title = merged.name,
                        detail = "Campos actualizados: $labels"
                    )
                }
            }

            if (includeHosts) {
                val collisionConflicts = analysis.conflicts.filterIsInstance<SyncConflict.HostNameCollisionConflict>()
                val handledInitIds = mutableSetOf<String>()
                val handledRespIds = mutableSetOf<String>()

                for (col in collisionConflicts) {
                    val hA = remapHostKey(col.initiatorHost, keyIdRemap)
                    val hB = remapHostKey(col.responderHost, keyIdRemap)
                    handledInitIds += hA.id
                    handledRespIds += hB.id
                    val res = effectiveResolutions[col.conflictId] as? SyncResolution.HostNameCollisionResolution
                        ?: SyncResolution.HostNameCollisionResolution(col.conflictId)

                    when (res.action) {
                        CollisionAction.REPLACE_WITH_INITIATOR -> {
                            hostsToUpsert[hA.id] = stripPasswordIfExcluded(hA, includePasswords)
                            hostIdsToDelete += hB.id
                            summaryItems += SyncPlanSummaryItem(
                                kind = SyncSummaryKind.UPDATED,
                                category = SyncCategory.HOSTS,
                                title = hA.name,
                                detail = "Equipo reemplazado por ${hA.primaryIp} (${initiator.deviceName})"
                            )
                        }
                        CollisionAction.REPLACE_WITH_RESPONDER -> {
                            hostsToUpsert[hB.id] = stripPasswordIfExcluded(hB, includePasswords)
                            hostIdsToDelete += hA.id
                            summaryItems += SyncPlanSummaryItem(
                                kind = SyncSummaryKind.UPDATED,
                                category = SyncCategory.HOSTS,
                                title = hB.name,
                                detail = "Equipo reemplazado por ${hB.primaryIp} (${responder.deviceName})"
                            )
                        }
                        CollisionAction.RENAME_BOTH -> {
                            val nameA = res.initiatorNewName.trim().ifBlank { "${hA.name} (${initiator.deviceName})" }
                            val nameB = res.responderNewName.trim().ifBlank { "${hB.name} (${responder.deviceName})" }
                            hostsToUpsert[hA.id] = stripPasswordIfExcluded(
                                hA.copy(name = nameA, updatedAt = nowMillis),
                                includePasswords
                            )
                            hostsToUpsert[hB.id] = stripPasswordIfExcluded(
                                hB.copy(name = nameB, updatedAt = nowMillis),
                                includePasswords
                            )
                            summaryItems += SyncPlanSummaryItem(
                                kind = SyncSummaryKind.RENAMED,
                                category = SyncCategory.HOSTS,
                                title = "$nameA / $nameB",
                                detail = "Equipos renombrados en ambos dispositivos"
                            )
                        }
                    }
                }

                for (hA in matchedPairs.unmatchedInitiator) {
                    if (hA.id in handledInitIds) continue
                    val delRes = deletionResolutions["del:host:${hA.id}"]
                    if (delRes?.action == DeletionAction.DELETE_ON_BOTH) {
                        hostIdsToDelete += hA.id
                        val tomb = SyncTombstoneRecord(SyncEntityType.HOST, hA.id, "${hA.name} (${hA.primaryIp})", nowMillis)
                        tombstonesToRecord[tomb.key()] = tomb
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.DELETED,
                            category = SyncCategory.HOSTS,
                            title = hA.name,
                            detail = "Equipo eliminado en ambos dispositivos"
                        )
                    } else {
                        hostsToUpsert[hA.id] = stripPasswordIfExcluded(hA, includePasswords)
                        tombstonesToClear += SyncTombstoneKey(SyncEntityType.HOST, hA.id)
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.ADDED,
                            category = SyncCategory.HOSTS,
                            title = hA.name,
                            detail = "${hA.sshUser}@${hA.primaryIp} copiado a ${responder.deviceName}"
                        )
                    }
                }

                for (hB in matchedPairs.unmatchedResponder) {
                    if (hB.id in handledRespIds) continue
                    val delRes = deletionResolutions["del:host:${hB.id}"]
                    if (delRes?.action == DeletionAction.DELETE_ON_BOTH) {
                        hostIdsToDelete += hB.id
                        val tomb = SyncTombstoneRecord(SyncEntityType.HOST, hB.id, "${hB.name} (${hB.primaryIp})", nowMillis)
                        tombstonesToRecord[tomb.key()] = tomb
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.DELETED,
                            category = SyncCategory.HOSTS,
                            title = hB.name,
                            detail = "Equipo eliminado en ambos dispositivos"
                        )
                    } else {
                        hostsToUpsert[hB.id] = stripPasswordIfExcluded(hB, includePasswords)
                        tombstonesToClear += SyncTombstoneKey(SyncEntityType.HOST, hB.id)
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.ADDED,
                            category = SyncCategory.HOSTS,
                            title = hB.name,
                            detail = "${hB.sshUser}@${hB.primaryIp} copiado a ${initiator.deviceName}"
                        )
                    }
                }
            }

            // Propagate host renames to parentHostOrMac references in virtual hosts
            if (renamedHostNames.isNotEmpty()) {
                for ((id, host) in hostsToUpsert.toMap()) {
                    val parentKey = host.parentHostOrMac.trim().lowercase()
                    val updatedParent = renamedHostNames[parentKey]
                    if (updatedParent != null && !host.hostType.isPhysical) {
                        hostsToUpsert[id] = host.copy(parentHostOrMac = updatedParent)
                    }
                }
            }
        }

        // 3. Resolve Snippets
        if (includeSnippets) {
            val matched = matchSnippets(initiator.snippets, responder.snippets)
            for ((sA, sB) in matched.matched) {
                val canonicalId = if (sA.id == sB.id) sA.id else pickCanonicalId(sA.id, sA.updatedAt, sB.id, sB.updatedAt)
                val cid = "snippet:$canonicalId"
                val hasDiff = sA.label.trim() != sB.label.trim() || sA.command.trim() != sB.command.trim()
                val res = effectiveResolutions[cid] as? SyncResolution.SnippetResolution

                if (!hasDiff) {
                    if (sA.id != canonicalId) snippetIdsToDelete += sA.id
                    if (sB.id != canonicalId) snippetIdsToDelete += sB.id
                    snippetsToUpsert[canonicalId] = sA.copy(id = canonicalId)
                } else {
                    when (res?.action) {
                        SnippetAction.USE_RESPONDER -> {
                            if (sA.id != canonicalId) snippetIdsToDelete += sA.id
                            if (sB.id != canonicalId) snippetIdsToDelete += sB.id
                            snippetsToUpsert[canonicalId] = sB.copy(id = canonicalId, updatedAt = nowMillis)
                            summaryItems += SyncPlanSummaryItem(
                                kind = SyncSummaryKind.UPDATED,
                                category = SyncCategory.SNIPPETS,
                                title = sB.label,
                                detail = "Snippet actualizado (${responder.deviceName})"
                            )
                        }
                        SnippetAction.RENAME_SINGLE -> {
                            if (sA.id != canonicalId) snippetIdsToDelete += sA.id
                            if (sB.id != canonicalId) snippetIdsToDelete += sB.id
                            val cmd = if (res.commandSource == SyncSide.RESPONDER) sB.command else sA.command
                            val newLabel = res.customLabel.trim().ifBlank { sA.label }
                            snippetsToUpsert[canonicalId] = sA.copy(
                                id = canonicalId,
                                label = newLabel,
                                command = cmd,
                                updatedAt = nowMillis
                            )
                            summaryItems += SyncPlanSummaryItem(
                                kind = SyncSummaryKind.RENAMED,
                                category = SyncCategory.SNIPPETS,
                                title = newLabel,
                                detail = "Snippet renombrado en ambos dispositivos"
                            )
                        }
                        SnippetAction.KEEP_BOTH -> {
                            val labelA = res.initiatorNewLabel.trim().ifBlank { "${sA.label} (${initiator.deviceName})" }
                            val labelB = res.responderNewLabel.trim().ifBlank { "${sB.label} (${responder.deviceName})" }
                            val idB = if (sB.id == sA.id) "${sB.id}_b" else sB.id
                            snippetsToUpsert[sA.id] = sA.copy(label = labelA, updatedAt = nowMillis)
                            snippetsToUpsert[idB] = sB.copy(id = idB, label = labelB, updatedAt = nowMillis)
                            summaryItems += SyncPlanSummaryItem(
                                kind = SyncSummaryKind.RENAMED,
                                category = SyncCategory.SNIPPETS,
                                title = "$labelA / $labelB",
                                detail = "Ambos snippets conservados con nombres distintos"
                            )
                        }
                        else -> {
                            if (sA.id != canonicalId) snippetIdsToDelete += sA.id
                            if (sB.id != canonicalId) snippetIdsToDelete += sB.id
                            snippetsToUpsert[canonicalId] = sA.copy(id = canonicalId, updatedAt = nowMillis)
                            summaryItems += SyncPlanSummaryItem(
                                kind = SyncSummaryKind.UPDATED,
                                category = SyncCategory.SNIPPETS,
                                title = sA.label,
                                detail = "Snippet actualizado (${initiator.deviceName})"
                            )
                        }
                    }
                }
                tombstonesToClear += SyncTombstoneKey(SyncEntityType.SNIPPET, canonicalId)
            }

            for (sA in matched.unmatchedInitiator) {
                val delRes = deletionResolutions["del:snippet:${sA.id}"]
                if (delRes?.action == DeletionAction.DELETE_ON_BOTH) {
                    snippetIdsToDelete += sA.id
                    val tomb = SyncTombstoneRecord(SyncEntityType.SNIPPET, sA.id, sA.label, nowMillis)
                    tombstonesToRecord[tomb.key()] = tomb
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.DELETED,
                        category = SyncCategory.SNIPPETS,
                        title = sA.label,
                        detail = "Snippet eliminado en ambos dispositivos"
                    )
                } else {
                    snippetsToUpsert[sA.id] = sA
                    tombstonesToClear += SyncTombstoneKey(SyncEntityType.SNIPPET, sA.id)
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.ADDED,
                        category = SyncCategory.SNIPPETS,
                        title = sA.label,
                        detail = "Snippet copiado a ${responder.deviceName}"
                    )
                }
            }

            for (sB in matched.unmatchedResponder) {
                val delRes = deletionResolutions["del:snippet:${sB.id}"]
                if (delRes?.action == DeletionAction.DELETE_ON_BOTH) {
                    snippetIdsToDelete += sB.id
                    val tomb = SyncTombstoneRecord(SyncEntityType.SNIPPET, sB.id, sB.label, nowMillis)
                    tombstonesToRecord[tomb.key()] = tomb
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.DELETED,
                        category = SyncCategory.SNIPPETS,
                        title = sB.label,
                        detail = "Snippet eliminado en ambos dispositivos"
                    )
                } else {
                    snippetsToUpsert[sB.id] = sB
                    tombstonesToClear += SyncTombstoneKey(SyncEntityType.SNIPPET, sB.id)
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.ADDED,
                        category = SyncCategory.SNIPPETS,
                        title = sB.label,
                        detail = "Snippet copiado a ${initiator.deviceName}"
                    )
                }
            }
        }

        // 4. Resolve Known Hosts
        if (includeKnownHosts) {
            val respByHost = responder.knownHosts.associateBy { it.hostAndPort }
            val matchedKeys = mutableSetOf<String>()

            for (kA in initiator.knownHosts) {
                val kB = respByHost[kA.hostAndPort]
                if (kB != null) {
                    matchedKeys += kA.hostAndPort
                    if (kA.fingerprintSha256 != kB.fingerprintSha256 || kA.keyType != kB.keyType) {
                        val cid = "known_host:${kA.hostAndPort}"
                        val res = effectiveResolutions[cid] as? SyncResolution.KnownHostResolution
                        val winner = if (res?.chosenSide == SyncSide.RESPONDER) kB else kA
                        knownHostsToUpsert[kA.hostAndPort] = winner
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.UPDATED,
                            category = SyncCategory.KNOWN_HOSTS,
                            title = kA.hostAndPort,
                            detail = "Huella TOFU seleccionada (${winner.keyType})"
                        )
                    } else {
                        knownHostsToUpsert[kA.hostAndPort] = if (kB.trustedAt > kA.trustedAt) kB else kA
                    }
                    tombstonesToClear += SyncTombstoneKey(SyncEntityType.KNOWN_HOST, kA.hostAndPort)
                } else {
                    val delRes = deletionResolutions["del:known_host:${kA.hostAndPort}"]
                    if (delRes?.action == DeletionAction.DELETE_ON_BOTH) {
                        knownHostKeysToDelete += kA.hostAndPort
                        val tomb = SyncTombstoneRecord(SyncEntityType.KNOWN_HOST, kA.hostAndPort, kA.hostAndPort, nowMillis)
                        tombstonesToRecord[tomb.key()] = tomb
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.DELETED,
                            category = SyncCategory.KNOWN_HOSTS,
                            title = kA.hostAndPort,
                            detail = "Host conocido eliminado en ambos"
                        )
                    } else {
                        knownHostsToUpsert[kA.hostAndPort] = kA
                        tombstonesToClear += SyncTombstoneKey(SyncEntityType.KNOWN_HOST, kA.hostAndPort)
                        summaryItems += SyncPlanSummaryItem(
                            kind = SyncSummaryKind.ADDED,
                            category = SyncCategory.KNOWN_HOSTS,
                            title = kA.hostAndPort,
                            detail = "Huella TOFU copiada a ${responder.deviceName}"
                        )
                    }
                }
            }

            for (kB in responder.knownHosts) {
                if (kB.hostAndPort in matchedKeys) continue
                val delRes = deletionResolutions["del:known_host:${kB.hostAndPort}"]
                if (delRes?.action == DeletionAction.DELETE_ON_BOTH) {
                    knownHostKeysToDelete += kB.hostAndPort
                    val tomb = SyncTombstoneRecord(SyncEntityType.KNOWN_HOST, kB.hostAndPort, kB.hostAndPort, nowMillis)
                    tombstonesToRecord[tomb.key()] = tomb
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.DELETED,
                        category = SyncCategory.KNOWN_HOSTS,
                        title = kB.hostAndPort,
                        detail = "Host conocido eliminado en ambos"
                    )
                } else {
                    knownHostsToUpsert[kB.hostAndPort] = kB
                    tombstonesToClear += SyncTombstoneKey(SyncEntityType.KNOWN_HOST, kB.hostAndPort)
                    summaryItems += SyncPlanSummaryItem(
                        kind = SyncSummaryKind.ADDED,
                        category = SyncCategory.KNOWN_HOSTS,
                        title = kB.hostAndPort,
                        detail = "Huella TOFU copiada a ${initiator.deviceName}"
                    )
                }
            }
        }

        // 5. Resolve Settings
        var settingsToApply: SyncAppSettingsRecord? = null
        if (includeSettings && initiator.settings != null && responder.settings != null) {
            val diffs = diffSettings(initiator.settings, responder.settings)
            if (diffs.isNotEmpty()) {
                val res = effectiveResolutions[SETTINGS_CONFLICT_ID] as? SyncResolution.SettingsResolution
                val choices = res?.fieldChoices.orEmpty()
                settingsToApply = mergeSettings(initiator.settings, responder.settings, choices)
                summaryItems += SyncPlanSummaryItem(
                    kind = SyncSummaryKind.SETTINGS,
                    category = SyncCategory.SETTINGS,
                    title = "Ajustes de aplicación",
                    detail = "${diffs.size} preferencia(s) unificadas"
                )
            }
        }

        val sortedPlanWithoutHash = SyncMergePlan(
            categories = categories,
            includePasswords = includePasswords,
            hostsToUpsert = hostsToUpsert.values.sortedBy { it.id },
            hostIdsToDelete = hostIdsToDelete.sorted(),
            sshKeysToUpsert = sshKeysToUpsert.values.sortedBy { it.id },
            sshKeyIdsToDelete = sshKeyIdsToDelete.sorted(),
            snippetsToUpsert = snippetsToUpsert.values.sortedBy { it.id },
            snippetIdsToDelete = snippetIdsToDelete.sorted(),
            knownHostsToUpsert = knownHostsToUpsert.values.sortedBy { it.hostAndPort },
            knownHostKeysToDelete = knownHostKeysToDelete.sorted(),
            settingsToApply = settingsToApply,
            tombstonesToClear = tombstonesToClear.sortedWith(compareBy({ it.entityType.name }, { it.entityId })),
            tombstonesToRecord = tombstonesToRecord.values.sortedWith(compareBy({ it.entityType.name }, { it.entityId })),
            summaryItems = summaryItems,
            planHash = ""
        )

        val hash = computePlanHash(sortedPlanWithoutHash)
        return sortedPlanWithoutHash.copy(planHash = hash)
    }

    fun computePlanHash(plan: SyncMergePlan): String {
        val canonical = plan.copy(planHash = "")
        val encoded = SyncProtocol.json.encodeToString(canonical)
        return SyncCrypto.sha256Hex(encoded.toByteArray(StandardCharsets.UTF_8))
    }

    fun verifyPlanHash(plan: SyncMergePlan): Boolean {
        if (plan.planHash.isBlank()) return false
        return SyncCrypto.constantTimeEquals(plan.planHash, computePlanHash(plan))
    }

    private fun buildTombstoneMap(
        tombstones: List<SyncTombstoneRecord>,
        lastSyncAt: Long?
    ): Map<SyncTombstoneKey, SyncTombstoneRecord> {
        if (lastSyncAt == null) return emptyMap()
        return tombstones
            .filter { it.deletedAt > lastSyncAt }
            .associateBy { it.key() }
    }

    private data class MatchedHostPair(
        val canonicalId: String,
        val initiator: SyncHostRecord,
        val responder: SyncHostRecord,
        val matchedByNaturalKey: Boolean
    )

    private data class HostMatchResult(
        val matched: List<MatchedHostPair>,
        val unmatchedInitiator: List<SyncHostRecord>,
        val unmatchedResponder: List<SyncHostRecord>
    )

    private fun matchHosts(
        initHosts: List<SyncHostRecord>,
        respHosts: List<SyncHostRecord>
    ): HostMatchResult {
        val respById = respHosts.associateBy { it.id }.toMutableMap()
        val matched = mutableListOf<MatchedHostPair>()
        val remainingInit = mutableListOf<SyncHostRecord>()

        for (hA in initHosts) {
            val hB = respById.remove(hA.id)
            if (hB != null) {
                matched += MatchedHostPair(
                    canonicalId = hA.id,
                    initiator = hA,
                    responder = hB,
                    matchedByNaturalKey = false
                )
            } else {
                remainingInit += hA
            }
        }

        val remainingResp = respById.values.toMutableList()
        val finalUnmatchedInit = mutableListOf<SyncHostRecord>()

        for (hA in remainingInit) {
            val natKey = hA.naturalKey()
            val idx = remainingResp.indexOfFirst { it.naturalKey() == natKey }
            if (idx >= 0) {
                val hB = remainingResp.removeAt(idx)
                val canonicalId = pickCanonicalId(hA.id, hA.createdAt, hB.id, hB.createdAt)
                matched += MatchedHostPair(
                    canonicalId = canonicalId,
                    initiator = hA,
                    responder = hB,
                    matchedByNaturalKey = true
                )
            } else {
                finalUnmatchedInit += hA
            }
        }

        return HostMatchResult(
            matched = matched,
            unmatchedInitiator = finalUnmatchedInit,
            unmatchedResponder = remainingResp
        )
    }

    private data class SnippetMatchResult(
        val matched: List<Pair<SyncSnippetRecord, SyncSnippetRecord>>,
        val unmatchedInitiator: List<SyncSnippetRecord>,
        val unmatchedResponder: List<SyncSnippetRecord>
    )

    private fun matchSnippets(
        initSnippets: List<SyncSnippetRecord>,
        respSnippets: List<SyncSnippetRecord>
    ): SnippetMatchResult {
        val respById = respSnippets.associateBy { it.id }.toMutableMap()
        val matched = mutableListOf<Pair<SyncSnippetRecord, SyncSnippetRecord>>()
        val remInit = mutableListOf<SyncSnippetRecord>()

        for (sA in initSnippets) {
            val sB = respById.remove(sA.id)
            if (sB != null) {
                matched += sA to sB
            } else {
                remInit += sA
            }
        }

        val remResp = respById.values.toMutableList()
        val finalUnmatchedInit = mutableListOf<SyncSnippetRecord>()
        for (sA in remInit) {
            val labelKey = sA.label.trim().lowercase()
            val idx = remResp.indexOfFirst { it.label.trim().lowercase() == labelKey }
            if (idx >= 0) {
                val sB = remResp.removeAt(idx)
                matched += sA to sB
            } else {
                finalUnmatchedInit += sA
            }
        }

        return SnippetMatchResult(matched, finalUnmatchedInit, remResp)
    }

    private fun diffHostFields(
        hA: SyncHostRecord,
        hB: SyncHostRecord,
        includeHosts: Boolean,
        includePasswords: Boolean
    ): List<HostFieldKey> {
        val diffs = mutableListOf<HostFieldKey>()
        if (includeHosts) {
            if (hA.name.trim() != hB.name.trim()) diffs += HostFieldKey.NAME
            if (hA.primaryIp.trim() != hB.primaryIp.trim()) diffs += HostFieldKey.PRIMARY_IP
            if (hA.sshPort != hB.sshPort) diffs += HostFieldKey.SSH_PORT
            if (hA.sshUser.trim() != hB.sshUser.trim()) diffs += HostFieldKey.SSH_USER
            if (hA.osLabel.trim() != hB.osLabel.trim()) diffs += HostFieldKey.OS_LABEL
            if (hA.hostType != hB.hostType) diffs += HostFieldKey.HOST_TYPE
            if (hA.parentHostOrMac.trim() != hB.parentHostOrMac.trim()) diffs += HostFieldKey.PARENT_HOST_OR_MAC
            if (hA.primaryViewerUri.trim() != hB.primaryViewerUri.trim()) diffs += HostFieldKey.PRIMARY_VIEWER_URI
            if (!altAddressesEqual(hA.alternativeAddresses, hB.alternativeAddresses)) {
                diffs += HostFieldKey.ALTERNATIVE_ADDRESSES
            }
        }

        val authDiffers = if (includeHosts) {
            hA.authType != hB.authType || hA.authKeyId != hB.authKeyId
        } else {
            false
        }
        val passwordDiffers = includePasswords &&
            (hA.authType == AuthType.PASSWORD || hB.authType == AuthType.PASSWORD) &&
            !SyncCrypto.constantTimeEquals(hA.passwordBase64, hB.passwordBase64)

        if (authDiffers || passwordDiffers) {
            diffs += HostFieldKey.AUTH_AND_PASSWORD
        }
        return diffs
    }

    private fun buildDefaultHostMatchResolution(
        conflictId: String,
        hA: SyncHostRecord,
        hB: SyncHostRecord,
        diffs: List<HostFieldKey>
    ): SyncResolution.HostMatchResolution {
        val defaultSide = if (hB.updatedAt > hA.updatedAt) SyncSide.RESPONDER else SyncSide.INITIATOR
        val pwdSide = if (hB.passwordUpdatedAt > hA.passwordUpdatedAt) {
            SyncSide.RESPONDER
        } else if (hA.passwordUpdatedAt > hB.passwordUpdatedAt) {
            SyncSide.INITIATOR
        } else {
            defaultSide
        }
        val choices = diffs.associateWith { field ->
            if (field == HostFieldKey.AUTH_AND_PASSWORD) pwdSide else defaultSide
        }
        val nameChoice = if (defaultSide == SyncSide.RESPONDER) {
            NameChoiceMode.USE_RESPONDER
        } else {
            NameChoiceMode.USE_INITIATOR
        }
        return SyncResolution.HostMatchResolution(
            conflictId = conflictId,
            nameChoice = nameChoice,
            fieldChoices = choices,
            altAddressesMode = AltAddressesMergeMode.MERGE_UNIQUE
        )
    }

    private fun mergeMatchedHost(
        canonicalId: String,
        hA: SyncHostRecord,
        hB: SyncHostRecord,
        includeHosts: Boolean,
        includePasswords: Boolean,
        resolution: SyncResolution.HostMatchResolution?,
        nowMillis: Long
    ): SyncHostRecord {
        fun pickSide(field: HostFieldKey): SyncSide =
            resolution?.fieldChoices?.get(field)
                ?: if (hB.updatedAt > hA.updatedAt) SyncSide.RESPONDER else SyncSide.INITIATOR

        val name = if (!includeHosts) {
            hA.name
        } else {
            when (resolution?.nameChoice) {
                NameChoiceMode.USE_RESPONDER -> hB.name
                NameChoiceMode.CUSTOM_RENAME -> resolution.customName.trim().ifBlank { hA.name }
                else -> hA.name
            }
        }

        val authSide = pickSide(HostFieldKey.AUTH_AND_PASSWORD)
        val authSource = if (authSide == SyncSide.RESPONDER) hB else hA
        val finalAuthType = if (includeHosts) authSource.authType else hA.authType
        val finalAuthKeyId = if (finalAuthType == AuthType.KEY) authSource.authKeyId else null
        val finalPasswordB64 = if (includePasswords && finalAuthType == AuthType.PASSWORD) {
            authSource.passwordBase64 ?: (if (authSide == SyncSide.RESPONDER) hA.passwordBase64 else hB.passwordBase64)
        } else {
            null
        }
        val finalPasswordUpdatedAt = if (includePasswords && finalAuthType == AuthType.PASSWORD) {
            maxOf(authSource.passwordUpdatedAt, nowMillis)
        } else {
            0L
        }

        val mergedAlts = if (!includeHosts) {
            hA.alternativeAddresses
        } else {
            when (resolution?.altAddressesMode ?: AltAddressesMergeMode.MERGE_UNIQUE) {
                AltAddressesMergeMode.USE_INITIATOR -> hA.alternativeAddresses
                AltAddressesMergeMode.USE_RESPONDER -> hB.alternativeAddresses
                AltAddressesMergeMode.MERGE_UNIQUE -> mergeAlternativeAddresses(
                    hA.alternativeAddresses,
                    hB.alternativeAddresses
                )
            }
        }

        val primaryIp = if (!includeHosts) hA.primaryIp else if (pickSide(HostFieldKey.PRIMARY_IP) == SyncSide.RESPONDER) hB.primaryIp else hA.primaryIp
        val sshPort = if (!includeHosts) hA.sshPort else if (pickSide(HostFieldKey.SSH_PORT) == SyncSide.RESPONDER) hB.sshPort else hA.sshPort
        val sshUser = if (!includeHosts) hA.sshUser else if (pickSide(HostFieldKey.SSH_USER) == SyncSide.RESPONDER) hB.sshUser else hA.sshUser
        val osLabel = if (!includeHosts) hA.osLabel else if (pickSide(HostFieldKey.OS_LABEL) == SyncSide.RESPONDER) hB.osLabel else hA.osLabel
        val hostType = if (!includeHosts) hA.hostType else if (pickSide(HostFieldKey.HOST_TYPE) == SyncSide.RESPONDER) hB.hostType else hA.hostType
        val parentHostOrMac = if (!includeHosts) hA.parentHostOrMac else if (pickSide(HostFieldKey.PARENT_HOST_OR_MAC) == SyncSide.RESPONDER) hB.parentHostOrMac else hA.parentHostOrMac
        val primaryViewerUri = if (!includeHosts) hA.primaryViewerUri else if (pickSide(HostFieldKey.PRIMARY_VIEWER_URI) == SyncSide.RESPONDER) hB.primaryViewerUri else hA.primaryViewerUri

        val safeIndex = if (hA.activeAddressIndex in mergedAlts.indices) hA.activeAddressIndex else -1

        return SyncHostRecord(
            id = canonicalId,
            name = name,
            primaryIp = primaryIp,
            sshPort = sshPort,
            sshUser = sshUser,
            osLabel = osLabel,
            hostType = hostType,
            parentHostOrMac = parentHostOrMac,
            authType = finalAuthType,
            authKeyId = finalAuthKeyId,
            primaryViewerUri = primaryViewerUri,
            alternativeAddresses = mergedAlts,
            activeAddressIndex = safeIndex,
            createdAt = minNonZero(hA.createdAt, hB.createdAt),
            updatedAt = maxOf(hA.updatedAt, hB.updatedAt, nowMillis),
            passwordUpdatedAt = finalPasswordUpdatedAt,
            passwordBase64 = finalPasswordB64
        )
    }

    private fun stripPasswordIfExcluded(host: SyncHostRecord, includePasswords: Boolean): SyncHostRecord =
        if (includePasswords) host else host.copy(passwordBase64 = null, passwordUpdatedAt = 0L)

    private fun remapHostKey(host: SyncHostRecord, keyIdRemap: Map<String, String>): SyncHostRecord {
        val remapped = host.authKeyId?.let { keyIdRemap[it] ?: it }
        return if (remapped != host.authKeyId) host.copy(authKeyId = remapped) else host
    }

    private fun altAddressesEqual(
        a: List<SyncAlternativeAddressRecord>,
        b: List<SyncAlternativeAddressRecord>
    ): Boolean {
        if (a.size != b.size) return false
        return a.zip(b).all { (x, y) ->
            x.label.trim() == y.label.trim() &&
                x.ip.trim() == y.ip.trim() &&
                x.viewerUri.trim() == y.viewerUri.trim()
        }
    }

    private fun mergeAlternativeAddresses(
        a: List<SyncAlternativeAddressRecord>,
        b: List<SyncAlternativeAddressRecord>
    ): List<SyncAlternativeAddressRecord> {
        val seen = linkedMapOf<String, SyncAlternativeAddressRecord>()
        for (item in a + b) {
            val key = "${item.ip.trim().lowercase()}|${item.viewerUri.trim().lowercase()}"
            if (!seen.containsKey(key)) {
                seen[key] = item
            }
        }
        return seen.values.toList()
    }

    private fun diffSettings(
        a: SyncAppSettingsRecord,
        b: SyncAppSettingsRecord
    ): List<SettingFieldDiff> {
        val diffs = mutableListOf<SettingFieldDiff>()
        fun check(key: String, label: String, valA: Any, valB: Any, fmt: (Any) -> String = { it.toString() }) {
            val equal = if (valA is Float && valB is Float) abs(valA - valB) < 0.001f else valA == valB
            if (!equal) {
                diffs += SettingFieldDiff(key, label, fmt(valA), fmt(valB))
            }
        }
        val boolFmt: (Any) -> String = { if (it as Boolean) "Activado" else "Desactivado" }

        check("connectionTimeoutSec", "Timeout de conexión", a.connectionTimeoutSec, b.connectionTimeoutSec) { "${it}s" }
        check("sshKeepAliveIntervalSec", "Keepalive SSH", a.sshKeepAliveIntervalSec, b.sshKeepAliveIntervalSec) {
            if (it == 0) "OFF" else "${it}s"
        }
        check("strictHostKeyVerification", "Verificación estricta TOFU", a.strictHostKeyVerification, b.strictHostKeyVerification, boolFmt)
        check("autoSshTunnelForViewer", "Túnel SSH automático para Viewer", a.autoSshTunnelForViewer, b.autoSshTunnelForViewer, boolFmt)
        check("wolPort", "Puerto UDP Wake-on-LAN", a.wolPort, b.wolPort) { "UDP $it" }
        check("autoStatusPollingEnabled", "Sondeo automático de estado", a.autoStatusPollingEnabled, b.autoStatusPollingEnabled, boolFmt)
        check("telemetryIntervalSec", "Intervalo de telemetría", a.telemetryIntervalSec, b.telemetryIntervalSec) { "${it}s" }
        check("powerOnWaitTimeoutSec", "Espera máxima encendido remoto", a.powerOnWaitTimeoutSec, b.powerOnWaitTimeoutSec) { "${it}s" }
        check("terminalFontSizeSp", "Tamaño fuente terminal", a.terminalFontSizeSp, b.terminalFontSizeSp) { "${it}sp" }
        check("terminalScrollbackLines", "Historial terminal (Scrollback)", a.terminalScrollbackLines, b.terminalScrollbackLines) { "$it líneas" }
        check("keepScreenOnDuringSession", "Mantener pantalla encendida", a.keepScreenOnDuringSession, b.keepScreenOnDuringSession, boolFmt)
        check("extraKeysHapticFeedback", "Vibración teclas extra", a.extraKeysHapticFeedback, b.extraKeysHapticFeedback, boolFmt)
        check("defaultInputMode", "Modo de entrada Viewer", a.defaultInputMode, b.defaultInputMode) { it.toString() }
        check("trackpadSensitivity", "Sensibilidad Trackpad", a.trackpadSensitivity, b.trackpadSensitivity) { "${it}x" }
        check("defaultScalingMode", "Escala predeterminada Viewer", a.defaultScalingMode, b.defaultScalingMode) { it.toString() }
        check("autoSyncClipboard", "Portapapeles automático Viewer", a.autoSyncClipboard, b.autoSyncClipboard, boolFmt)
        check("keepSessionsInBackground", "Sesiones en segundo plano", a.keepSessionsInBackground, b.keepSessionsInBackground, boolFmt)
        check("requireBiometricForCredentials", "Bloqueo biométrico", a.requireBiometricForCredentials, b.requireBiometricForCredentials, boolFmt)

        return diffs
    }

    private fun mergeSettings(
        a: SyncAppSettingsRecord,
        b: SyncAppSettingsRecord,
        choices: Map<String, SyncSide>
    ): SyncAppSettingsRecord {
        fun <T> pick(key: String, valA: T, valB: T): T =
            if (choices[key] == SyncSide.RESPONDER) valB else valA

        return SyncAppSettingsRecord(
            connectionTimeoutSec = pick("connectionTimeoutSec", a.connectionTimeoutSec, b.connectionTimeoutSec),
            sshKeepAliveIntervalSec = pick("sshKeepAliveIntervalSec", a.sshKeepAliveIntervalSec, b.sshKeepAliveIntervalSec),
            strictHostKeyVerification = pick("strictHostKeyVerification", a.strictHostKeyVerification, b.strictHostKeyVerification),
            autoSshTunnelForViewer = pick("autoSshTunnelForViewer", a.autoSshTunnelForViewer, b.autoSshTunnelForViewer),
            wolPort = pick("wolPort", a.wolPort, b.wolPort),
            autoStatusPollingEnabled = pick("autoStatusPollingEnabled", a.autoStatusPollingEnabled, b.autoStatusPollingEnabled),
            telemetryIntervalSec = pick("telemetryIntervalSec", a.telemetryIntervalSec, b.telemetryIntervalSec),
            powerOnWaitTimeoutSec = pick("powerOnWaitTimeoutSec", a.powerOnWaitTimeoutSec, b.powerOnWaitTimeoutSec),
            terminalFontSizeSp = pick("terminalFontSizeSp", a.terminalFontSizeSp, b.terminalFontSizeSp),
            terminalScrollbackLines = pick("terminalScrollbackLines", a.terminalScrollbackLines, b.terminalScrollbackLines),
            keepScreenOnDuringSession = pick("keepScreenOnDuringSession", a.keepScreenOnDuringSession, b.keepScreenOnDuringSession),
            extraKeysHapticFeedback = pick("extraKeysHapticFeedback", a.extraKeysHapticFeedback, b.extraKeysHapticFeedback),
            defaultInputMode = pick("defaultInputMode", a.defaultInputMode, b.defaultInputMode),
            trackpadSensitivity = pick("trackpadSensitivity", a.trackpadSensitivity, b.trackpadSensitivity),
            defaultScalingMode = pick("defaultScalingMode", a.defaultScalingMode, b.defaultScalingMode),
            autoSyncClipboard = pick("autoSyncClipboard", a.autoSyncClipboard, b.autoSyncClipboard),
            keepSessionsInBackground = pick("keepSessionsInBackground", a.keepSessionsInBackground, b.keepSessionsInBackground),
            requireBiometricForCredentials = pick("requireBiometricForCredentials", a.requireBiometricForCredentials, b.requireBiometricForCredentials)
        )
    }

    private fun pickCanonicalId(idA: String, createdA: Long, idB: String, createdB: Long): String {
        if (idA == idB) return idA
        return when {
            createdA > 0L && createdB > 0L && createdA != createdB -> if (createdA < createdB) idA else idB
            else -> if (idA < idB) idA else idB
        }
    }

    private fun minNonZero(a: Long, b: Long): Long = when {
        a > 0L && b > 0L -> minOf(a, b)
        a > 0L -> a
        else -> b
    }

    companion object {
        const val SETTINGS_CONFLICT_ID = "settings:all"
    }
}
