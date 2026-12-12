package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.ConnectionProtocol
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConnectHostUseCaseTest {

    private lateinit var hostRepo: FakeHostRepository
    private lateinit var keyRepo: FakeSshKeyRepository
    private lateinit var knownHostRepo: FakeKnownHostRepository
    private lateinit var settingsRepo: FakeSettingsRepository
    private lateinit var vault: FakeSecureVault
    private lateinit var sshManager: FakeSshSessionManager
    private lateinit var viewerManager: FakeViewerSessionManager
    private lateinit var useCase: ConnectHostUseCase

    @Before
    fun setUp() {
        hostRepo = FakeHostRepository()
        keyRepo = FakeSshKeyRepository()
        knownHostRepo = FakeKnownHostRepository()
        settingsRepo = FakeSettingsRepository()
        vault = FakeSecureVault()
        sshManager = FakeSshSessionManager()
        viewerManager = FakeViewerSessionManager()
        useCase = ConnectHostUseCase(
            hostRepository = hostRepo,
            sshKeyRepository = keyRepo,
            knownHostRepository = knownHostRepo,
            settingsRepository = settingsRepo,
            secureVault = vault,
            sshSessionManager = sshManager,
            viewerSessionManager = viewerManager
        )
    }

    @Test
    fun `PROMPT host returns RequirePasswordPrompt without opening socket`() = runTest {
        hostRepo.saveHost(
            HostConfig(
                id = "h1",
                name = "Debian Lab",
                primaryIp = "192.168.1.20",
                hostType = HostType.PHYSICAL_SERVER,
                authType = AuthType.PROMPT
            )
        )

        val outcome = useCase("h1", ConnectionProtocol.SSH)

        assertTrue(outcome is ConnectHostOutcome.RequirePasswordPrompt)
        val prompt = outcome as ConnectHostOutcome.RequirePasswordPrompt
        assertEquals("h1", prompt.hostId)
        assertEquals("192.168.1.20", prompt.effectiveIp)
        assertEquals(0, sshManager.openCallCount)
    }

    @Test
    fun `PROMPT host with ephemeral password and savePassword true encrypts password, upgrades authType, and wipes buffer`() =
        runTest {
            hostRepo.saveHost(
                HostConfig(
                    id = "h1",
                    name = "Debian Lab",
                    primaryIp = "192.168.1.20",
                    hostType = HostType.PHYSICAL_SERVER,
                    authType = AuthType.PROMPT
                )
            )
            val passwordChars = "supersecret".toCharArray()

            val outcome = useCase(
                hostId = "h1",
                protocol = ConnectionProtocol.SSH,
                ephemeralPassword = passwordChars,
                savePassword = true
            )

            assertTrue(outcome is ConnectHostOutcome.Connected)
            assertEquals("supersecret", sshManager.lastOpenedCredentialsPassword)
            assertEquals("supersecret", vault.passwords["h1"])
            assertEquals(AuthType.PASSWORD, hostRepo.getHostById("h1")?.authType)
            assertTrue(passwordChars.all { it == '\u0000' })
        }

    @Test
    fun `PROMPT host with ephemeral password and savePassword false does not persist password`() =
        runTest {
            hostRepo.saveHost(
                HostConfig(
                    id = "h1",
                    name = "Debian Lab",
                    primaryIp = "192.168.1.20",
                    hostType = HostType.PHYSICAL_SERVER,
                    authType = AuthType.PROMPT
                )
            )
            val passwordChars = "onceonly".toCharArray()

            val outcome = useCase(
                hostId = "h1",
                protocol = ConnectionProtocol.SSH,
                ephemeralPassword = passwordChars,
                savePassword = false
            )

            assertTrue(outcome is ConnectHostOutcome.Connected)
            assertFalse(vault.hasHostPassword("h1"))
            assertEquals(AuthType.PROMPT, hostRepo.getHostById("h1")?.authType)
            assertTrue(passwordChars.all { it == '\u0000' })
        }

    @Test
    fun `KEY host returns MissingSshKey when key or vault entry is missing`() = runTest {
        hostRepo.saveHost(
            HostConfig(
                id = "h2",
                name = "Proxmox",
                primaryIp = "10.0.0.5",
                hostType = HostType.PROXMOX_VE,
                authType = AuthType.KEY,
                authKeyId = "non-existent-key"
            )
        )

        val outcome = useCase("h2", ConnectionProtocol.SSH)

        assertEquals(ConnectHostOutcome.Failed(TesshError.MissingSshKey), outcome)
        assertEquals(0, sshManager.openCallCount)
    }

    @Test
    fun `KEY host decrypts private key from vault and connects`() = runTest {
        val keyRecord = SshKeyRecord(
            id = "k1",
            name = "homelab-ed25519",
            algorithm = SshKeyAlgorithm.ED25519,
            publicKeyOpenSsh = "ssh-ed25519 AAAA homelab",
            fingerprintSha256 = "SHA256:abc"
        )
        keyRepo.saveKey(keyRecord, "alias_k1")
        vault.storePrivateKey("alias_k1", "PRIVATE_BYTES".toByteArray())
        hostRepo.saveHost(
            HostConfig(
                id = "h2",
                name = "Proxmox",
                primaryIp = "10.0.0.5",
                hostType = HostType.PROXMOX_VE,
                authType = AuthType.KEY,
                authKeyId = "k1"
            )
        )

        val outcome = useCase("h2", ConnectionProtocol.SSH)

        assertTrue(outcome is ConnectHostOutcome.Connected)
        assertEquals("k1", sshManager.lastOpenedKeyId)
    }

    @Test
    fun `HostKeyChanged maps to HostKeyMismatchWarning and trustHostKeyAndReconnect persists and retries`() =
        runTest {
            vault.storeHostPassword("h3", "pass123".toCharArray())
            hostRepo.saveHost(
                HostConfig(
                    id = "h3",
                    name = "Prod",
                    primaryIp = "10.0.0.99",
                    hostType = HostType.PHYSICAL_SERVER,
                    authType = AuthType.PASSWORD
                )
            )
            sshManager.nextOpenResult = TesshResult.Failure(
                TesshError.HostKeyChanged(
                    hostAndPort = "10.0.0.99:22",
                    expectedFingerprint = "SHA256:old",
                    actualFingerprint = "SHA256:new",
                    keyType = "ssh-ed25519"
                )
            )

            val first = useCase("h3", ConnectionProtocol.SSH)
            assertTrue(first is ConnectHostOutcome.HostKeyMismatchWarning)

            val retry = useCase.trustHostKeyAndReconnect(
                hostId = "h3",
                protocol = ConnectionProtocol.SSH,
                hostAndPort = "10.0.0.99:22",
                keyType = "ssh-ed25519",
                fingerprintSha256 = "SHA256:new"
            )

            assertTrue(retry is ConnectHostOutcome.Connected)
            assertTrue(sshManager.lastAcceptNewHostKey)
            val savedKnownHost = knownHostRepo.getKnownHost("10.0.0.99:22")
            assertNotNull(savedKnownHost)
            assertEquals("SHA256:new", savedKnownHost?.fingerprintSha256)
        }

    @Test
    fun `VIEWER connection rejects invalid or empty viewer URI with UnsupportedViewerScheme`() = runTest {
        vault.storeHostPassword("h4", "pass".toCharArray())
        hostRepo.saveHost(
            HostConfig(
                id = "h4",
                name = "NoViewer",
                primaryIp = "10.0.0.4",
                hostType = HostType.QEMU_KVM,
                authType = AuthType.PASSWORD,
                primaryViewerUri = "rdp://10.0.0.4:3389"
            )
        )

        val outcome = useCase("h4", ConnectionProtocol.VIEWER)

        assertEquals(ConnectHostOutcome.Failed(TesshError.UnsupportedViewerScheme), outcome)
        assertEquals(0, viewerManager.openCallCount)
    }

    @Test
    fun `reconnectSshSession resolves stored password credentials and reconnects in place`() = runTest {
        vault.storeHostPassword("h5", "savedPass".toCharArray())
        hostRepo.saveHost(
            HostConfig(
                id = "h5",
                name = "AppServer",
                primaryIp = "10.0.0.50",
                hostType = HostType.PHYSICAL_SERVER,
                authType = AuthType.PASSWORD
            )
        )

        val outcome = useCase.reconnectSshSession(sessionId = "ssh-existing-1", hostId = "h5")

        assertEquals(
            ConnectHostOutcome.Connected("ssh-existing-1", ConnectionProtocol.SSH, "h5"),
            outcome
        )
        assertEquals(listOf("ssh-existing-1" to "password:savedPass"), sshManager.reconnectCalls)
    }

    @Test
    fun `reconnectSshSession returns RequirePasswordPrompt for PROMPT host and trusts changed host key in place`() =
        runTest {
            hostRepo.saveHost(
                HostConfig(
                    id = "h6",
                    name = "PromptServer",
                    primaryIp = "10.0.0.60",
                    hostType = HostType.PHYSICAL_SERVER,
                    authType = AuthType.PROMPT
                )
            )

            val promptOutcome = useCase.reconnectSshSession("ssh-keep-buf", "h6")
            assertTrue(promptOutcome is ConnectHostOutcome.RequirePasswordPrompt)
            assertTrue(sshManager.reconnectCalls.isEmpty())

            sshManager.nextReconnectResult = TesshResult.Failure(
                TesshError.HostKeyChanged("10.0.0.60:22", "SHA256:old", "SHA256:new", "ssh-ed25519")
            )
            val mismatch = useCase.reconnectSshSession(
                sessionId = "ssh-keep-buf",
                hostId = "h6",
                ephemeralPassword = "pw".toCharArray()
            )
            assertTrue(mismatch is ConnectHostOutcome.HostKeyMismatchWarning)

            val trusted = useCase.trustHostKeyAndReconnect(
                hostId = "h6",
                protocol = ConnectionProtocol.SSH,
                hostAndPort = "10.0.0.60:22",
                keyType = "ssh-ed25519",
                fingerprintSha256 = "SHA256:new",
                ephemeralPassword = "pw".toCharArray(),
                reconnectSessionId = "ssh-keep-buf"
            )
            assertEquals(
                ConnectHostOutcome.Connected("ssh-keep-buf", ConnectionProtocol.SSH, "h6"),
                trusted
            )
            assertEquals("SHA256:new", knownHostRepo.getKnownHost("10.0.0.60:22")?.fingerprintSha256)
            assertEquals(0, sshManager.openCallCount)
        }
}
