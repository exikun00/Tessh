package com.exikun00.tessh.core.network.telemetry

import com.exikun00.tessh.domain.model.HostType

/**
 * Builds shell-safe remote hypervisor power-on commands and parses Proxmox VMID/CTID listings.
 */
object HypervisorCommandBuilder {

    const val PROXMOX_QM_LIST_COMMAND = "qm list"
    const val PROXMOX_PCT_LIST_COMMAND = "pct list"

    fun buildVirshStartCommand(guestName: String): String =
        "virsh start \"${escapeDoubleQuotes(guestName.trim())}\""

    fun buildProxmoxStartCommand(vmid: String): String =
        "qm start ${sanitizeNumericId(vmid)}"

    fun buildPctStartCommand(ctid: String): String =
        "pct start ${sanitizeNumericId(ctid)}"

    fun buildLxcStartFallbackCommand(containerName: String): String =
        "lxc-start -n \"${escapeDoubleQuotes(containerName.trim())}\""

    /**
     * Builds the start command for a virtual host type when the target ID (for Proxmox/PCT)
     * has already been resolved or is directly numeric.
     */
    fun buildStartCommand(
        hostType: HostType,
        guestName: String,
        resolvedId: String? = null
    ): String? {
        val trimmedName = guestName.trim()
        if (trimmedName.isEmpty()) return null

        return when (hostType) {
            HostType.QEMU_KVM,
            HostType.QEMU_SPICE -> buildVirshStartCommand(trimmedName)

            HostType.PROXMOX_VE -> {
                val id = resolvedId?.takeIf { isNumericId(it) }
                    ?: trimmedName.takeIf { isNumericId(it) }
                    ?: return null
                buildProxmoxStartCommand(id)
            }

            HostType.LXC_CONTAINER -> {
                val ctid = resolvedId?.takeIf { isNumericId(it) }
                    ?: trimmedName.takeIf { isNumericId(it) }
                if (ctid != null) {
                    "${buildPctStartCommand(ctid)} || ${buildLxcStartFallbackCommand(trimmedName)}"
                } else {
                    buildLxcStartFallbackCommand(trimmedName)
                }
            }

            HostType.PHYSICAL_SERVER,
            HostType.WORKSTATION -> null
        }
    }

    /**
     * Parses `qm list` output and returns the matching VMID for [guestName] (matching by
     * exact VMID or case-insensitive VM name).
     *
     * Example `qm list` output:
     * ```
     *       VMID NAME                 STATUS     MEM(MB)    BOOTDISK(GB) PID
     *        100 ubuntu-srv           stopped    4096              32.00 0
     *        101 win11-workstation    running    8192              64.00 2451
     * ```
     */
    fun parseProxmoxVmid(qmListOutput: String, guestName: String): String? {
        val target = guestName.trim()
        if (target.isEmpty()) return null

        for (rawLine in qmListOutput.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("VMID", ignoreCase = true)) continue
            val cols = trimmed.split(WHITESPACE_REGEX)
            if (cols.size < 2) continue
            val vmid = cols[0]
            val name = cols[1]
            if (!isNumericId(vmid)) continue
            if (vmid == target || name.equals(target, ignoreCase = true)) {
                return vmid
            }
        }
        return null
    }

    /**
     * Parses `pct list` output and returns the matching CTID for [containerName].
     *
     * Example `pct list` output (Lock column is optional):
     * ```
     * VMID       Status     Lock         Name
     * 102        stopped                 pihole-dns
     * 103        running    backup       reverse-proxy
     * ```
     */
    fun parseProxmoxCtid(pctListOutput: String, containerName: String): String? {
        val target = containerName.trim()
        if (target.isEmpty()) return null

        for (rawLine in pctListOutput.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("VMID", ignoreCase = true)) continue
            val cols = trimmed.split(WHITESPACE_REGEX)
            if (cols.size < 3) continue
            val ctid = cols[0]
            val name = cols.last()
            if (!isNumericId(ctid)) continue
            if (ctid == target || name.equals(target, ignoreCase = true)) {
                return ctid
            }
        }
        return null
    }

    fun isNumericId(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.isNotEmpty() && trimmed.all { it.isDigit() }
    }

    fun escapeDoubleQuotes(value: String): String {
        val sb = StringBuilder(value.length)
        for (ch in value) {
            when (ch) {
                '\\', '"', '$', '`' -> {
                    sb.append('\\')
                    sb.append(ch)
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun sanitizeNumericId(id: String): String {
        val trimmed = id.trim()
        require(isNumericId(trimmed)) { "Invalid numeric VM/CT ID: $id" }
        return trimmed
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}
