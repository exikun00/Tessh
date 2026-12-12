package com.exikun00.tessh.domain.sync

import com.exikun00.tessh.domain.model.AlternativeAddress
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.model.ViewerScaleMode
import kotlinx.serialization.Serializable

data class SyncDeviceIdentity(
    val deviceId: String,
    val deviceName: String
)

data class DiscoveredSyncDevice(
    val deviceId: String,
    val deviceName: String,
    val hostAddress: String,
    val port: Int,
    val isManual: Boolean = false
)

data class SyncPeerSummary(
    val peerDeviceId: String,
    val peerDeviceName: String,
    val lastSyncAt: Long,
    val lastSyncPlanHash: String
)

@Serializable
enum class SyncSide {
    INITIATOR,
    RESPONDER
}

@Serializable
data class SyncAlternativeAddressRecord(
    val id: String,
    val label: String,
    val ip: String,
    val viewerUri: String = ""
) {
    fun toDomain(): AlternativeAddress = AlternativeAddress(
        id = id,
        label = label,
        ip = ip,
        viewerUri = viewerUri
    )

    companion object {
        fun fromDomain(address: AlternativeAddress): SyncAlternativeAddressRecord =
            SyncAlternativeAddressRecord(
                id = address.id,
                label = address.label,
                ip = address.ip,
                viewerUri = address.viewerUri
            )
    }
}

@Serializable
data class SyncHostRecord(
    val id: String,
    val name: String,
    val primaryIp: String,
    val sshPort: Int = 22,
    val sshUser: String = "root",
    val osLabel: String = "",
    val hostType: HostType,
    val parentHostOrMac: String = "",
    val authType: AuthType = AuthType.PROMPT,
    val authKeyId: String? = null,
    val primaryViewerUri: String = "",
    val alternativeAddresses: List<SyncAlternativeAddressRecord> = emptyList(),
    val activeAddressIndex: Int = -1,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val passwordUpdatedAt: Long = 0L,
    val passwordBase64: String? = null
) {
    fun toHostConfig(): HostConfig {
        val domainAlts = alternativeAddresses.map { it.toDomain() }
        val safeIndex = if (activeAddressIndex in domainAlts.indices) activeAddressIndex else -1
        return HostConfig(
            id = id,
            name = name,
            primaryIp = primaryIp,
            sshPort = sshPort,
            sshUser = sshUser,
            osLabel = osLabel,
            hostType = hostType,
            parentHostOrMac = parentHostOrMac,
            authType = authType,
            authKeyId = if (authType == AuthType.KEY) authKeyId else null,
            primaryViewerUri = primaryViewerUri,
            alternativeAddresses = domainAlts,
            activeAddressIndex = safeIndex
        )
    }

    fun naturalKey(): String = "${primaryIp.trim().lowercase()}|$sshPort|${sshUser.trim()}"
}

@Serializable
data class SyncSshKeyRecord(
    val id: String,
    val name: String,
    val algorithm: SshKeyAlgorithm,
    val publicKeyOpenSsh: String,
    val fingerprintSha256: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val privateKeyBase64: String? = null
) {
    fun toDomain(): SshKeyRecord = SshKeyRecord(
        id = id,
        name = name,
        algorithm = algorithm,
        publicKeyOpenSsh = publicKeyOpenSsh,
        fingerprintSha256 = fingerprintSha256
    )
}

@Serializable
data class SyncSnippetRecord(
    val id: String,
    val label: String,
    val command: String,
    val sortOrder: Int = 0,
    val updatedAt: Long = 0L
) {
    fun toDomain(): CommandSnippet = CommandSnippet(
        id = id,
        label = label,
        command = command
    )
}

@Serializable
data class SyncKnownHostRecord(
    val hostAndPort: String,
    val keyType: String,
    val fingerprintSha256: String,
    val trustedAt: Long
) {
    fun toDomain(): KnownHost = KnownHost(
        hostAndPort = hostAndPort,
        keyType = keyType,
        fingerprintSha256 = fingerprintSha256,
        trustedAt = trustedAt
    )

    companion object {
        fun fromDomain(knownHost: KnownHost): SyncKnownHostRecord = SyncKnownHostRecord(
            hostAndPort = knownHost.hostAndPort,
            keyType = knownHost.keyType,
            fingerprintSha256 = knownHost.fingerprintSha256,
            trustedAt = knownHost.trustedAt
        )
    }
}

@Serializable
data class SyncAppSettingsRecord(
    val connectionTimeoutSec: Int,
    val sshKeepAliveIntervalSec: Int,
    val strictHostKeyVerification: Boolean,
    val autoSshTunnelForViewer: Boolean,
    val wolPort: Int,
    val autoStatusPollingEnabled: Boolean,
    val telemetryIntervalSec: Int,
    val powerOnWaitTimeoutSec: Int,
    val terminalFontSizeSp: Int,
    val terminalScrollbackLines: Int,
    val keepScreenOnDuringSession: Boolean,
    val extraKeysHapticFeedback: Boolean,
    val defaultInputMode: RemoteInputMode,
    val trackpadSensitivity: Float,
    val defaultScalingMode: ViewerScaleMode,
    val autoSyncClipboard: Boolean,
    val keepSessionsInBackground: Boolean,
    val requireBiometricForCredentials: Boolean
) {
    fun toDomain(): AppSettings = AppSettings(
        connectionTimeoutSec = connectionTimeoutSec,
        sshKeepAliveIntervalSec = sshKeepAliveIntervalSec,
        strictHostKeyVerification = strictHostKeyVerification,
        autoSshTunnelForViewer = autoSshTunnelForViewer,
        wolPort = wolPort,
        autoStatusPollingEnabled = autoStatusPollingEnabled,
        telemetryIntervalSec = telemetryIntervalSec,
        powerOnWaitTimeoutSec = powerOnWaitTimeoutSec,
        terminalFontSizeSp = terminalFontSizeSp,
        terminalScrollbackLines = terminalScrollbackLines,
        keepScreenOnDuringSession = keepScreenOnDuringSession,
        extraKeysHapticFeedback = extraKeysHapticFeedback,
        defaultInputMode = defaultInputMode,
        trackpadSensitivity = trackpadSensitivity,
        defaultScalingMode = defaultScalingMode,
        autoSyncClipboard = autoSyncClipboard,
        keepSessionsInBackground = keepSessionsInBackground,
        requireBiometricForCredentials = requireBiometricForCredentials
    )

    companion object {
        fun fromDomain(s: AppSettings): SyncAppSettingsRecord = SyncAppSettingsRecord(
            connectionTimeoutSec = s.connectionTimeoutSec,
            sshKeepAliveIntervalSec = s.sshKeepAliveIntervalSec,
            strictHostKeyVerification = s.strictHostKeyVerification,
            autoSshTunnelForViewer = s.autoSshTunnelForViewer,
            wolPort = s.wolPort,
            autoStatusPollingEnabled = s.autoStatusPollingEnabled,
            telemetryIntervalSec = s.telemetryIntervalSec,
            powerOnWaitTimeoutSec = s.powerOnWaitTimeoutSec,
            terminalFontSizeSp = s.terminalFontSizeSp,
            terminalScrollbackLines = s.terminalScrollbackLines,
            keepScreenOnDuringSession = s.keepScreenOnDuringSession,
            extraKeysHapticFeedback = s.extraKeysHapticFeedback,
            defaultInputMode = s.defaultInputMode,
            trackpadSensitivity = s.trackpadSensitivity,
            defaultScalingMode = s.defaultScalingMode,
            autoSyncClipboard = s.autoSyncClipboard,
            keepSessionsInBackground = s.keepSessionsInBackground,
            requireBiometricForCredentials = s.requireBiometricForCredentials
        )
    }
}

@Serializable
data class SyncTombstoneKey(
    val entityType: SyncEntityType,
    val entityId: String
)

@Serializable
data class SyncTombstoneRecord(
    val entityType: SyncEntityType,
    val entityId: String,
    val displayName: String,
    val deletedAt: Long
) {
    fun key(): SyncTombstoneKey = SyncTombstoneKey(entityType, entityId)
}

@Serializable
data class SyncSnapshot(
    val deviceId: String,
    val deviceName: String,
    val capturedAt: Long,
    val categories: Set<SyncCategory>,
    val hosts: List<SyncHostRecord> = emptyList(),
    val sshKeys: List<SyncSshKeyRecord> = emptyList(),
    val snippets: List<SyncSnippetRecord> = emptyList(),
    val knownHosts: List<SyncKnownHostRecord> = emptyList(),
    val settings: SyncAppSettingsRecord? = null,
    val tombstones: List<SyncTombstoneRecord> = emptyList()
)

@Serializable
enum class HostFieldKey(val label: String) {
    NAME("Nombre"),
    PRIMARY_IP("IP / Host principal"),
    SSH_PORT("Puerto SSH"),
    SSH_USER("Usuario SSH"),
    OS_LABEL("Sistema Operativo"),
    HOST_TYPE("Tipo de equipo"),
    PARENT_HOST_OR_MAC("MAC WoL / Nodo padre"),
    AUTH_AND_PASSWORD("Autenticación y contraseña"),
    PRIMARY_VIEWER_URI("URI Remote Viewer"),
    ALTERNATIVE_ADDRESSES("Direcciones alternativas")
}

@Serializable
enum class AltAddressesMergeMode {
    MERGE_UNIQUE,
    USE_INITIATOR,
    USE_RESPONDER
}

@Serializable
enum class NameChoiceMode {
    USE_INITIATOR,
    USE_RESPONDER,
    CUSTOM_RENAME
}

@Serializable
enum class CollisionAction {
    RENAME_BOTH,
    REPLACE_WITH_INITIATOR,
    REPLACE_WITH_RESPONDER
}

@Serializable
enum class SnippetAction {
    USE_INITIATOR,
    USE_RESPONDER,
    RENAME_SINGLE,
    KEEP_BOTH
}

@Serializable
enum class DeletionAction {
    DELETE_ON_BOTH,
    KEEP_ON_BOTH
}

@Serializable
data class SettingFieldDiff(
    val key: String,
    val label: String,
    val initiatorDisplay: String,
    val responderDisplay: String
)

@Serializable
sealed class SyncConflict {
    abstract val conflictId: String
    abstract val category: SyncCategory

    @Serializable
    data class HostMatchConflict(
        override val conflictId: String,
        val canonicalHostId: String,
        val initiatorHost: SyncHostRecord,
        val responderHost: SyncHostRecord,
        val differingFields: List<HostFieldKey>,
        val matchedByNaturalKey: Boolean
    ) : SyncConflict() {
        override val category: SyncCategory = SyncCategory.HOSTS
    }

    @Serializable
    data class HostNameCollisionConflict(
        override val conflictId: String,
        val initiatorHost: SyncHostRecord,
        val responderHost: SyncHostRecord
    ) : SyncConflict() {
        override val category: SyncCategory = SyncCategory.HOSTS
    }

    @Serializable
    data class SshKeyNameConflict(
        override val conflictId: String,
        val canonicalKeyId: String,
        val initiatorKey: SyncSshKeyRecord,
        val responderKey: SyncSshKeyRecord
    ) : SyncConflict() {
        override val category: SyncCategory = SyncCategory.SSH_KEYS
    }

    @Serializable
    data class SshKeyNameCollisionConflict(
        override val conflictId: String,
        val initiatorKey: SyncSshKeyRecord,
        val responderKey: SyncSshKeyRecord
    ) : SyncConflict() {
        override val category: SyncCategory = SyncCategory.SSH_KEYS
    }

    @Serializable
    data class SnippetConflict(
        override val conflictId: String,
        val canonicalSnippetId: String,
        val initiatorSnippet: SyncSnippetRecord,
        val responderSnippet: SyncSnippetRecord
    ) : SyncConflict() {
        override val category: SyncCategory = SyncCategory.SNIPPETS
    }

    @Serializable
    data class KnownHostConflict(
        override val conflictId: String,
        val hostAndPort: String,
        val initiatorKnownHost: SyncKnownHostRecord,
        val responderKnownHost: SyncKnownHostRecord
    ) : SyncConflict() {
        override val category: SyncCategory = SyncCategory.KNOWN_HOSTS
    }

    @Serializable
    data class SettingsConflict(
        override val conflictId: String,
        val diffs: List<SettingFieldDiff>
    ) : SyncConflict() {
        override val category: SyncCategory = SyncCategory.SETTINGS
    }

    @Serializable
    data class DeletionConflict(
        override val conflictId: String,
        val entityType: SyncEntityType,
        val entityId: String,
        val displayName: String,
        val deletedBy: SyncSide,
        val deletedAt: Long,
        val survivingUpdatedAt: Long
    ) : SyncConflict() {
        override val category: SyncCategory
            get() = when (entityType) {
                SyncEntityType.HOST -> SyncCategory.HOSTS
                SyncEntityType.SSH_KEY -> SyncCategory.SSH_KEYS
                SyncEntityType.SNIPPET -> SyncCategory.SNIPPETS
                SyncEntityType.KNOWN_HOST -> SyncCategory.KNOWN_HOSTS
            }
    }
}

@Serializable
sealed class SyncResolution {
    abstract val conflictId: String

    @Serializable
    data class HostMatchResolution(
        override val conflictId: String,
        val nameChoice: NameChoiceMode = NameChoiceMode.USE_INITIATOR,
        val customName: String = "",
        val fieldChoices: Map<HostFieldKey, SyncSide> = emptyMap(),
        val altAddressesMode: AltAddressesMergeMode = AltAddressesMergeMode.MERGE_UNIQUE
    ) : SyncResolution()

    @Serializable
    data class HostNameCollisionResolution(
        override val conflictId: String,
        val action: CollisionAction = CollisionAction.RENAME_BOTH,
        val initiatorNewName: String = "",
        val responderNewName: String = ""
    ) : SyncResolution()

    @Serializable
    data class SshKeyNameResolution(
        override val conflictId: String,
        val nameChoice: NameChoiceMode = NameChoiceMode.USE_INITIATOR,
        val customName: String = ""
    ) : SyncResolution()

    @Serializable
    data class SshKeyNameCollisionResolution(
        override val conflictId: String,
        val action: CollisionAction = CollisionAction.RENAME_BOTH,
        val initiatorNewName: String = "",
        val responderNewName: String = ""
    ) : SyncResolution()

    @Serializable
    data class SnippetResolution(
        override val conflictId: String,
        val action: SnippetAction = SnippetAction.USE_INITIATOR,
        val customLabel: String = "",
        val commandSource: SyncSide = SyncSide.INITIATOR,
        val initiatorNewLabel: String = "",
        val responderNewLabel: String = ""
    ) : SyncResolution()

    @Serializable
    data class KnownHostResolution(
        override val conflictId: String,
        val chosenSide: SyncSide = SyncSide.INITIATOR
    ) : SyncResolution()

    @Serializable
    data class SettingsResolution(
        override val conflictId: String,
        val fieldChoices: Map<String, SyncSide> = emptyMap()
    ) : SyncResolution()

    @Serializable
    data class DeletionResolution(
        override val conflictId: String,
        val action: DeletionAction = DeletionAction.KEEP_ON_BOTH
    ) : SyncResolution()
}

@Serializable
enum class SyncSummaryKind {
    ADDED,
    UPDATED,
    RENAMED,
    DELETED,
    SETTINGS
}

@Serializable
data class SyncPlanSummaryItem(
    val kind: SyncSummaryKind,
    val category: SyncCategory,
    val title: String,
    val detail: String
)

@Serializable
data class SyncMergePlan(
    val categories: Set<SyncCategory>,
    val includePasswords: Boolean,
    val hostsToUpsert: List<SyncHostRecord>,
    val hostIdsToDelete: List<String>,
    val sshKeysToUpsert: List<SyncSshKeyRecord>,
    val sshKeyIdsToDelete: List<String>,
    val snippetsToUpsert: List<SyncSnippetRecord>,
    val snippetIdsToDelete: List<String>,
    val knownHostsToUpsert: List<SyncKnownHostRecord>,
    val knownHostKeysToDelete: List<String>,
    val settingsToApply: SyncAppSettingsRecord?,
    val tombstonesToClear: List<SyncTombstoneKey>,
    val tombstonesToRecord: List<SyncTombstoneRecord>,
    val summaryItems: List<SyncPlanSummaryItem>,
    val planHash: String
)
