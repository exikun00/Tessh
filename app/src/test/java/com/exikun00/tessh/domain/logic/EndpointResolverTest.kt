package com.exikun00.tessh.domain.logic

import com.exikun00.tessh.domain.model.AlternativeAddress
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.ViewerProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointResolverTest {

    private val resolver = EndpointResolver()

    private fun sampleHost(
        activeAddressIndex: Int = -1,
        primaryIp: String = "192.168.1.50",
        sshPort: Int = 2222,
        primaryViewerUri: String = "spice://192.168.1.50:5900",
        alternatives: List<AlternativeAddress> = listOf(
            AlternativeAddress(
                id = "alt-1",
                label = "Tailscale",
                ip = "100.64.0.10",
                viewerUri = "spice://100.64.0.10:5900"
            ),
            AlternativeAddress(
                id = "alt-2",
                label = "VPN WireGuard",
                ip = "10.8.0.50",
                viewerUri = ""
            )
        )
    ): HostConfig = HostConfig(
        id = "host-1",
        name = "Proxmox-Node-1",
        primaryIp = primaryIp,
        sshPort = sshPort,
        hostType = HostType.PROXMOX_VE,
        primaryViewerUri = primaryViewerUri,
        alternativeAddresses = alternatives,
        activeAddressIndex = activeAddressIndex
    )

    @Test
    fun `activeAddressIndex -1 returns primary ip, port and viewer uri`() {
        val resolved = resolver.resolve(sampleHost(activeAddressIndex = -1))

        assertEquals("192.168.1.50", resolved.ip)
        assertEquals(2222, resolved.sshPort)
        assertEquals("spice://192.168.1.50:5900", resolved.viewerUri)
        assertEquals("Principal", resolved.routeLabel)
        assertEquals(-1, resolved.activeAddressIndex)
        assertTrue(resolved.hasViewerUri)
        assertEquals("192.168.1.50:2222", resolved.hostAndPort)
    }

    @Test
    fun `out of bounds positive index falls back to primary endpoint`() {
        val resolved = EndpointResolver.resolveEndpoint(sampleHost(activeAddressIndex = 5))

        assertEquals("192.168.1.50", resolved.ip)
        assertEquals(2222, resolved.sshPort)
        assertEquals("spice://192.168.1.50:5900", resolved.viewerUri)
        assertEquals("Principal", resolved.routeLabel)
        assertEquals(-1, resolved.activeAddressIndex)
    }

    @Test
    fun `negative index below -1 falls back to primary endpoint`() {
        val resolved = EndpointResolver.resolveEndpoint(sampleHost(activeAddressIndex = -3))

        assertEquals("192.168.1.50", resolved.ip)
        assertEquals("spice://192.168.1.50:5900", resolved.viewerUri)
        assertEquals(-1, resolved.activeAddressIndex)
    }

    @Test
    fun `index 0 with empty alternatives list falls back to primary endpoint`() {
        val host = sampleHost(activeAddressIndex = 0, alternatives = emptyList())
        val resolved = EndpointResolver.resolveEndpoint(host)

        assertEquals("192.168.1.50", resolved.ip)
        assertEquals("spice://192.168.1.50:5900", resolved.viewerUri)
        assertEquals(-1, resolved.activeAddressIndex)
    }

    @Test
    fun `valid alternative address with viewerUri uses alternative ip and viewerUri`() {
        val resolved = EndpointResolver.resolveEndpoint(sampleHost(activeAddressIndex = 0))

        assertEquals("100.64.0.10", resolved.ip)
        assertEquals(2222, resolved.sshPort)
        assertEquals("spice://100.64.0.10:5900", resolved.viewerUri)
        assertEquals("Tailscale", resolved.routeLabel)
        assertEquals(0, resolved.activeAddressIndex)
    }

    @Test
    fun `valid alternative address with blank viewerUri falls back to primaryViewerUri`() {
        val resolved = EndpointResolver.resolveEndpoint(sampleHost(activeAddressIndex = 1))

        assertEquals("10.8.0.50", resolved.ip)
        assertEquals(2222, resolved.sshPort)
        assertEquals("spice://192.168.1.50:5900", resolved.viewerUri)
        assertEquals("VPN WireGuard", resolved.routeLabel)
        assertEquals(1, resolved.activeAddressIndex)
    }

    @Test
    fun `valid alternative address with blank ip and label falls back cleanly`() {
        val host = sampleHost(
            activeAddressIndex = 0,
            primaryViewerUri = "",
            alternatives = listOf(
                AlternativeAddress(id = "a", label = "   ", ip = "  ", viewerUri = "  ")
            )
        )
        val resolved = EndpointResolver.resolveEndpoint(host)

        assertEquals("192.168.1.50", resolved.ip)
        assertEquals("", resolved.viewerUri)
        assertFalse(resolved.hasViewerUri)
        assertEquals("Ruta 1", resolved.routeLabel)
        assertEquals(0, resolved.activeAddressIndex)
    }

    @Test
    fun `parseViewerScheme recognizes vnc, spice and spice+tls case-insensitively`() {
        assertEquals(ViewerProtocol.VNC, EndpointResolver.parseViewerScheme("vnc://10.0.0.1:5901"))
        assertEquals(ViewerProtocol.VNC, EndpointResolver.parseViewerScheme("  VNC://host.local  "))
        assertEquals(ViewerProtocol.SPICE, EndpointResolver.parseViewerScheme("spice://127.0.0.1:5900"))
        assertEquals(ViewerProtocol.SPICE, EndpointResolver.parseViewerScheme("SPICE://[::1]:5905"))
        assertEquals(ViewerProtocol.SPICE, EndpointResolver.parseViewerScheme("spice+tls://pve.lan:61000"))
        assertEquals(ViewerProtocol.SPICE, EndpointResolver.parseViewerScheme("SPICE+TLS://10.0.0.5"))
        assertTrue(EndpointResolver.isSpiceTlsUri("spice+tls://pve.lan:61000"))
        assertTrue(EndpointResolver.isSpiceTlsUri("  SPICE+TLS://10.0.0.5  "))
        assertFalse(EndpointResolver.isSpiceTlsUri("spice://pve.lan:5900"))
        assertFalse(EndpointResolver.isSpiceTlsUri("vnc://pve.lan:5900"))
        assertNull(EndpointResolver.parseViewerScheme("rdp://10.0.0.1:3389"))
        assertNull(EndpointResolver.parseViewerScheme(""))
    }

    @Test
    fun `parseViewerHostAndPort parses ipv4, default port, spice+tls, ipv6 and rejects invalid uris`() {
        assertEquals(
            "192.168.1.10" to 5902,
            EndpointResolver.parseViewerHostAndPort("vnc://192.168.1.10:5902")
        )
        assertEquals(
            "desktop.lan" to 5900,
            EndpointResolver.parseViewerHostAndPort("vnc://desktop.lan")
        )
        assertEquals(
            "::1" to 5905,
            EndpointResolver.parseViewerHostAndPort("spice://[::1]:5905")
        )
        assertEquals(
            "::1" to 5900,
            EndpointResolver.parseViewerHostAndPort("spice://[::1]")
        )
        assertEquals(
            "pve.lan" to 5901,
            EndpointResolver.parseViewerHostAndPort("spice+tls://pve.lan")
        )
        assertEquals(
            "pve.lan" to 61000,
            EndpointResolver.parseViewerHostAndPort("spice+tls://pve.lan:61000?password=abc")
        )
        assertEquals(
            "::1" to 5901,
            EndpointResolver.parseViewerHostAndPort("spice+tls://[::1]")
        )
        assertEquals(
            "::1" to 61001,
            EndpointResolver.parseViewerHostAndPort("spice+tls://[::1]:61001?password=secret")
        )
        assertNull(EndpointResolver.parseViewerHostAndPort("vnc://192.168.1.10:70000"))
        assertNull(EndpointResolver.parseViewerHostAndPort("vnc://192.168.1.10:0"))
        assertNull(EndpointResolver.parseViewerHostAndPort("vnc://"))
        assertNull(EndpointResolver.parseViewerHostAndPort("spice+tls://"))
        assertNull(EndpointResolver.parseViewerHostAndPort("ssh://192.168.1.10:22"))
    }

    @Test
    fun `parseViewerPassword and parseViewerUri extract url-decoded password and tls flag`() {
        assertEquals(
            "my secret!+1",
            EndpointResolver.parseViewerPassword("spice+tls://pve.lan:61000?password=my%20secret%21%2B1")
        )
        assertEquals(
            "ticket123",
            EndpointResolver.parseViewerPassword("spice://10.0.0.2:5900/?foo=bar&password=ticket123#section")
        )
        assertNull(EndpointResolver.parseViewerPassword("spice://10.0.0.2:5900"))
        assertNull(EndpointResolver.parseViewerPassword("spice://10.0.0.2:5900?password="))

        val parsed = EndpointResolver.parseViewerUri("spice+tls://10.0.0.5:61002?password=p%40ss")!!
        assertEquals(ViewerProtocol.SPICE, parsed.protocol)
        assertEquals("10.0.0.5", parsed.host)
        assertEquals(61002, parsed.port)
        assertTrue(parsed.useTls)
        assertEquals("p@ss", String(parsed.password!!))
        parsed.clearSecrets()
        assertTrue(parsed.password!!.all { it == '\u0000' })
    }
}
