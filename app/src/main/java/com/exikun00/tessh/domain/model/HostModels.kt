package com.exikun00.tessh.domain.model

import com.exikun00.tessh.domain.logic.EndpointResolver

enum class HostType(val label: String, val isPhysical: Boolean) {
    PHYSICAL_SERVER("Servidor Físico", true),
    WORKSTATION("PC / Workstation", true),
    QEMU_KVM("QEMU / KVM", false),
    PROXMOX_VE("Proxmox VE", false),
    LXC_CONTAINER("LXC Container", false),
    QEMU_SPICE("QEMU / SPICE", false)
}

enum class AuthType {
    PROMPT,
    KEY,
    PASSWORD
}

enum class SshKeyAlgorithm(val label: String) {
    ED25519("Ed25519"),
    RSA_4096("RSA 4096"),
    ECDSA("ECDSA")
}

data class AlternativeAddress(
    val id: String,
    val label: String,
    val ip: String,
    val viewerUri: String = ""
)

data class HostConfig(
    val id: String,
    val name: String,
    val primaryIp: String,
    val sshPort: Int = 22,
    val sshUser: String = "root",
    val osLabel: String = "",
    val hostType: HostType,
    val parentHostOrMac: String = "", // MAC Wake-on-LAN si es físico, Nodo Padre si es virtual
    val authType: AuthType = AuthType.PROMPT,
    val authKeyId: String? = null,
    val primaryViewerUri: String = "",
    val alternativeAddresses: List<AlternativeAddress> = emptyList(),
    val activeAddressIndex: Int = -1 // -1 = Dirección Principal
)

data class CommandSnippet(
    val id: String,
    val label: String,
    val command: String
)

data class SshKeyRecord(
    val id: String,
    val name: String,
    val algorithm: SshKeyAlgorithm,
    val publicKeyOpenSsh: String,
    val fingerprintSha256: String
)

data class KnownHost(
    val hostAndPort: String,
    val keyType: String,
    val fingerprintSha256: String,
    val trustedAt: Long
)

enum class HostStatus {
    ONLINE,
    STOPPED,
    BOOTING,
    UNKNOWN
}

data class HostTelemetry(
    val cpuPercent: Int? = null,
    val ramUsedGb: Double? = null,
    val ramTotalGb: Double? = null
) {
    val hasMetrics: Boolean
        get() = cpuPercent != null || (ramUsedGb != null && ramTotalGb != null)
}

data class HostWithRuntimeState(
    val config: HostConfig,
    val status: HostStatus = HostStatus.UNKNOWN,
    val telemetry: HostTelemetry = HostTelemetry(),
    val resolvedEndpoint: ResolvedEndpoint = EndpointResolver.resolveEndpoint(config)
)
