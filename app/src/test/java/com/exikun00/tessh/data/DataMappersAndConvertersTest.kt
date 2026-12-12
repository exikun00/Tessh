package com.exikun00.tessh.data

import com.exikun00.tessh.data.local.TesshDatabase
import com.exikun00.tessh.data.local.TesshTypeConverters
import com.exikun00.tessh.data.local.entity.AlternativeAddressEntity
import com.exikun00.tessh.data.local.entity.CommandSnippetEntity
import com.exikun00.tessh.data.local.relation.HostWithAddresses
import com.exikun00.tessh.data.mapper.toAlternativeAddressEntities
import com.exikun00.tessh.data.mapper.toDomain
import com.exikun00.tessh.data.mapper.toEntity
import com.exikun00.tessh.domain.model.AlternativeAddress
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class DataMappersAndConvertersTest {

    private val converters = TesshTypeConverters()

    @Test
    fun `HostConfig maps to Room entities and back preserving sorted alternative addresses`() {
        val original = HostConfig(
            id = "host-1",
            name = "Proxmox-01",
            primaryIp = "192.168.1.10",
            sshPort = 2222,
            sshUser = "admin",
            osLabel = "Debian 12",
            hostType = HostType.PROXMOX_VE,
            parentHostOrMac = "pve-master",
            authType = AuthType.KEY,
            authKeyId = "key-123",
            primaryViewerUri = "vnc://192.168.1.10:5900",
            alternativeAddresses = listOf(
                AlternativeAddress(
                    id = "alt-1",
                    label = "Tailscale",
                    ip = "100.64.0.10",
                    viewerUri = "vnc://100.64.0.10:5900"
                ),
                AlternativeAddress(
                    id = "alt-2",
                    label = "WireGuard",
                    ip = "10.8.0.10",
                    viewerUri = ""
                )
            ),
            activeAddressIndex = 0
        )

        val hostEntity = original.toEntity(createdAt = 1_700_000_000L)
        val altEntities = original.toAlternativeAddressEntities()
        assertEquals(listOf(0, 1), altEntities.map { it.sortOrder })
        assertEquals(listOf("host-1", "host-1"), altEntities.map { it.hostId })

        // Simulate Room returning child rows out of order
        val reversedRelation = HostWithAddresses(
            host = hostEntity,
            alternativeAddresses = altEntities.reversed()
        )
        val mapped = reversedRelation.toDomain()
        assertEquals(original, mapped)
    }

    @Test
    fun `SshKeyRecord KnownHost and CommandSnippet entities map cleanly`() {
        val keyRecord = SshKeyRecord(
            id = "key-1",
            name = "lab-ed25519",
            algorithm = SshKeyAlgorithm.ED25519,
            publicKeyOpenSsh = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAITest lab-ed25519",
            fingerprintSha256 = "SHA256:abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG"
        )
        val keyEntity = keyRecord.toEntity(
            encryptedPrivateKeyAlias = "vault_key_1",
            createdAt = 12345L
        )
        assertEquals("vault_key_1", keyEntity.encryptedPrivateKeyAlias)
        assertEquals(12345L, keyEntity.createdAt)
        assertEquals(keyRecord, keyEntity.toDomain())

        val knownHost = KnownHost(
            hostAndPort = "192.168.1.10:22",
            keyType = "ssh-ed25519",
            fingerprintSha256 = "SHA256:fingerprint123",
            trustedAt = 99999L
        )
        assertEquals(knownHost, knownHost.toEntity().toDomain())

        val snippetEntity = CommandSnippetEntity(
            id = "s-1",
            label = "logs",
            command = "journalctl -xe",
            sortOrder = 3
        )
        val snippet = snippetEntity.toDomain()
        assertEquals("s-1", snippet.id)
        assertEquals("logs", snippet.label)
        assertEquals("journalctl -xe", snippet.command)
    }

    @Test
    fun `TesshTypeConverters round-trips all enums and handles unknown values safely`() {
        for (type in HostType.entries) {
            assertEquals(type, converters.toHostType(converters.fromHostType(type)))
        }
        for (auth in AuthType.entries) {
            assertEquals(auth, converters.toAuthType(converters.fromAuthType(auth)))
        }
        for (alg in SshKeyAlgorithm.entries) {
            assertEquals(alg, converters.toSshKeyAlgorithm(converters.fromSshKeyAlgorithm(alg)))
        }

        assertEquals(HostType.PHYSICAL_SERVER, converters.toHostType("UNKNOWN"))
        assertEquals(AuthType.PROMPT, converters.toAuthType("UNKNOWN"))
        assertEquals(SshKeyAlgorithm.ED25519, converters.toSshKeyAlgorithm("UNKNOWN"))
    }

    @Test
    fun `TesshDatabase preloads exactly 3 required default snippets in order`() {
        val defaults = TesshDatabase.DEFAULT_SNIPPETS
        assertEquals(3, defaults.size)
        assertEquals(listOf("clear", "htop", "ls"), defaults.map { it.label })
        assertEquals(listOf("clear", "htop", "ls -la"), defaults.map { it.command })
        assertEquals(listOf(0, 1, 2), defaults.map { it.sortOrder })
    }
}
