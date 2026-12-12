package com.exikun00.tessh.core.network.telemetry

import com.exikun00.tessh.domain.model.HostType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HypervisorCommandBuilderTest {

    @Test
    fun `builds virsh start command for QEMU KVM and QEMU SPICE with shell escaping`() {
        assertEquals(
            "virsh start \"ubuntu-dev\"",
            HypervisorCommandBuilder.buildStartCommand(HostType.QEMU_KVM, "ubuntu-dev")
        )
        assertEquals(
            "virsh start \"win11-spice\"",
            HypervisorCommandBuilder.buildStartCommand(HostType.QEMU_SPICE, "win11-spice")
        )
        assertEquals(
            "virsh start \"vm-\\\"test\\\"-\\\$1\"",
            HypervisorCommandBuilder.buildVirshStartCommand("vm-\"test\"-\$1")
        )
    }

    @Test
    fun `parses Proxmox qm list output and builds qm start command`() {
        val qmList = """
                  VMID NAME                 STATUS     MEM(MB)    BOOTDISK(GB) PID
                   100 debian-lab           stopped    4096              32.00 0
                   101 Win11-Workstation    running    8192              64.00 2451
                   205 k3s-node-01          stopped    4096              50.00 0
        """.trimIndent()

        assertEquals("100", HypervisorCommandBuilder.parseProxmoxVmid(qmList, "debian-lab"))
        assertEquals("101", HypervisorCommandBuilder.parseProxmoxVmid(qmList, "win11-workstation"))
        assertEquals("205", HypervisorCommandBuilder.parseProxmoxVmid(qmList, "205"))
        assertNull(HypervisorCommandBuilder.parseProxmoxVmid(qmList, "missing-vm"))

        assertEquals(
            "qm start 100",
            HypervisorCommandBuilder.buildStartCommand(HostType.PROXMOX_VE, "debian-lab", resolvedId = "100")
        )
        assertEquals(
            "qm start 205",
            HypervisorCommandBuilder.buildStartCommand(HostType.PROXMOX_VE, "205")
        )
        // Non-numeric Proxmox name without resolved VMID requires qm list lookup first
        assertNull(HypervisorCommandBuilder.buildStartCommand(HostType.PROXMOX_VE, "debian-lab"))
    }

    @Test
    fun `parses Proxmox pct list with and without lock column and builds LXC commands`() {
        val pctList = """
            VMID       Status     Lock         Name
            102        stopped                 pihole-dns
            103        running    backup       reverse-proxy
        """.trimIndent()

        assertEquals("102", HypervisorCommandBuilder.parseProxmoxCtid(pctList, "pihole-dns"))
        assertEquals("103", HypervisorCommandBuilder.parseProxmoxCtid(pctList, "REVERSE-PROXY"))
        assertEquals("103", HypervisorCommandBuilder.parseProxmoxCtid(pctList, "103"))
        assertNull(HypervisorCommandBuilder.parseProxmoxCtid(pctList, "unknown-ct"))

        assertEquals(
            "pct start 102 || lxc-start -n \"pihole-dns\"",
            HypervisorCommandBuilder.buildStartCommand(HostType.LXC_CONTAINER, "pihole-dns", resolvedId = "102")
        )
        assertEquals(
            "lxc-start -n \"standalone-ct\"",
            HypervisorCommandBuilder.buildStartCommand(HostType.LXC_CONTAINER, "standalone-ct")
        )
    }

    @Test
    fun `returns null start command for physical hosts`() {
        assertNull(HypervisorCommandBuilder.buildStartCommand(HostType.PHYSICAL_SERVER, "rack-01"))
        assertNull(HypervisorCommandBuilder.buildStartCommand(HostType.WORKSTATION, "desktop"))
    }
}
