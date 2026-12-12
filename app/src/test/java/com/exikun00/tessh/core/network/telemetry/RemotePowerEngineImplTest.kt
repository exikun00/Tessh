package com.exikun00.tessh.core.network.telemetry

import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.SshTunnelHandle
import com.exikun00.tessh.domain.engine.WolEngine
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.model.SshSessionState
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.SecureVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePowerEngineImplTest {

    private val parentHypervisor = HostConfig(
        id = "pve-1",
        name = "proxmox-01",
        primaryIp = "192.168.1.10",
        sshPort = 22,
        sshUser = "root",
        hostType = HostType.PHYSICAL_SERVER,
        authType = AuthType.PASSWORD
    )

    @Test
    fun `physical host delegates to WolEngine with configured wolPort`() = runTest {
        val fakeWol = FakeWolEngine()
        val engine = createEngine(wolEngine = fakeWol)

        val physicalHost = HostConfig(
            id = "pc-1",
            name = "Workstation",
            primaryIp = "192.168.1.50",
            hostType = HostType.WORKSTATION,
            parentHostOrMac = "AA:BB:CC:11:22:33"
        )
        val settings = AppSettings(wolPort = 9)

        val result = engine.powerOnHost(physicalHost, settings)
        assertTrue(result.isSuccess)
        assertEquals("AA:BB:CC:11:22:33", fakeWol.lastMac)
        assertEquals(9, fakeWol.lastPort)
    }

    @Test
    fun `virtual host returns ParentHypervisorNotFound when parent is missing`() = runTest {
        val engine = createEngine(hosts = emptyList())
        val vm = HostConfig(
            id = "vm-1",
            name = "ubuntu-dev",
            primaryIp = "192.168.1.60",
            hostType = HostType.QEMU_KVM,
            parentHostOrMac = "nonexistent-node"
        )

        val result = engine.powerOnHost(vm, AppSettings())
        assertEquals(TesshError.ParentHypervisorNotFound, result.errorOrNull())
    }

    @Test
    fun `QEMU KVM executes virsh start on parent hypervisor`() = runTest {
        val executedCommands = mutableListOf<String>()
        val fakeSsh = FakeSshSessionManager { cmd ->
            executedCommands.add(cmd)
            TesshResult.Success("Domain ubuntu-dev started\n")
        }
        val engine = createEngine(hosts = listOf(parentHypervisor), ssh = fakeSsh)

        val vm = HostConfig(
            id = "vm-1",
            name = "ubuntu-dev",
            primaryIp = "192.168.1.60",
            hostType = HostType.QEMU_KVM,
            parentHostOrMac = "proxmox-01"
        )

        val result = engine.powerOnHost(vm, AppSettings())
        assertTrue(result.isSuccess)
        assertEquals(listOf("virsh start \"ubuntu-dev\""), executedCommands)
    }

    @Test
    fun `PROXMOX VE resolves VMID via qm list and executes qm start`() = runTest {
        val executedCommands = mutableListOf<String>()
        val fakeSsh = FakeSshSessionManager { cmd ->
            executedCommands.add(cmd)
            if (cmd == "qm list") {
                TesshResult.Success(
                    """
                          VMID NAME        STATUS  MEM(MB) BOOTDISK(GB) PID
                           104 k3s-worker  stopped 4096    32.00        0
                    """.trimIndent()
                )
            } else {
                TesshResult.Success("")
            }
        }
        val engine = createEngine(hosts = listOf(parentHypervisor), ssh = fakeSsh)

        val vm = HostConfig(
            id = "vm-pve",
            name = "k3s-worker",
            primaryIp = "192.168.1.104",
            hostType = HostType.PROXMOX_VE,
            parentHostOrMac = "192.168.1.10"
        )

        val result = engine.powerOnHost(vm, AppSettings())
        assertTrue(result.isSuccess)
        assertEquals(listOf("qm list", "qm start 104"), executedCommands)
    }

    @Test
    fun `LXC container falls back to lxc-start when pct is unavailable`() = runTest {
        val executedCommands = mutableListOf<String>()
        val fakeSsh = FakeSshSessionManager { cmd ->
            executedCommands.add(cmd)
            if (cmd == "pct list") {
                TesshResult.Failure(TesshError.HypervisorCommandFailed("pct: command not found"))
            } else {
                TesshResult.Success("")
            }
        }
        val engine = createEngine(hosts = listOf(parentHypervisor), ssh = fakeSsh)

        val ct = HostConfig(
            id = "ct-1",
            name = "dns-proxy",
            primaryIp = "192.168.1.120",
            hostType = HostType.LXC_CONTAINER,
            parentHostOrMac = "proxmox-01"
        )

        val result = engine.powerOnHost(ct, AppSettings())
        assertTrue(result.isSuccess)
        assertEquals(listOf("pct list", "lxc-start -n \"dns-proxy\""), executedCommands)
    }

    @Test
    fun `propagates HypervisorCommandFailed stderr on non-zero exit`() = runTest {
        val fakeSsh = FakeSshSessionManager {
            TesshResult.Failure(TesshError.HypervisorCommandFailed("error: failed to get domain 'broken'"))
        }
        val engine = createEngine(hosts = listOf(parentHypervisor), ssh = fakeSsh)
        val vm = HostConfig(
            id = "vm-err",
            name = "broken",
            primaryIp = "192.168.1.77",
            hostType = HostType.QEMU_SPICE,
            parentHostOrMac = "proxmox-01"
        )

        val result = engine.powerOnHost(vm, AppSettings())
        assertEquals(
            TesshError.HypervisorCommandFailed("error: failed to get domain 'broken'"),
            result.errorOrNull()
        )
    }

    private fun createEngine(
        hosts: List<HostConfig> = listOf(parentHypervisor),
        ssh: SshSessionManager = FakeSshSessionManager { TesshResult.Success("") },
        wolEngine: WolEngine = FakeWolEngine()
    ): RemotePowerEngineImpl {
        return RemotePowerEngineImpl(
            hostRepository = FakeHostRepository(hosts),
            sshSessionManager = ssh,
            wolEngine = wolEngine,
            hostMonitorManager = FakeHostMonitorManager(),
            secureVault = FakeSecureVault(),
            sshKeyRepository = FakeSshKeyRepository()
        )
    }

    private class FakeWolEngine : WolEngine {
        var lastMac: String? = null
        var lastPort: Int? = null
        override fun validateMacAddress(mac: String): Boolean = true
        override fun buildMagicPacket(mac: String): ByteArray = ByteArray(102)
        override suspend fun sendWakeOnLan(macAddress: String, port: Int): TesshResult<Unit> {
            lastMac = macAddress
            lastPort = port
            return TesshResult.Success(Unit)
        }
    }

    private class FakeHostRepository(private val hosts: List<HostConfig>) : HostRepository {
        override fun observeHosts(): Flow<List<HostConfig>> = flowOf(hosts)
        override fun observeHost(hostId: String): Flow<HostConfig?> = flowOf(hosts.find { it.id == hostId })
        override suspend fun getHostById(hostId: String): HostConfig? = hosts.find { it.id == hostId }
        override suspend fun findHostByNameOrIp(query: String): HostConfig? =
            hosts.find { it.name.equals(query, ignoreCase = true) || it.primaryIp == query }
        override suspend fun saveHost(host: HostConfig) {}
        override suspend fun deleteHost(hostId: String) {}
        override suspend fun updateActiveAddressIndex(hostId: String, activeAddressIndex: Int) {}
        override suspend fun updateHostAuth(hostId: String, authType: AuthType, authKeyId: String?) {}
    }

    private class FakeSshSessionManager(
        private val onExec: (String) -> TesshResult<String>
    ) : SshSessionManager {
        override val sessions: StateFlow<Map<String, SshSessionState>> = MutableStateFlow(emptyMap())
        override suspend fun openSession(
            host: HostConfig,
            endpoint: ResolvedEndpoint,
            credentials: AuthCredentials,
            settings: AppSettings,
            acceptNewHostKey: Boolean
        ): TesshResult<String> = TesshResult.Failure(TesshError.Unknown("unused"))
        override suspend fun sendInput(sessionId: String, bytes: ByteArray) {}
        override suspend fun sendText(sessionId: String, text: String) {}
        override suspend fun sendSnippet(sessionId: String, snippet: CommandSnippet) {}
        override suspend fun resizeTerminal(sessionId: String, cols: Int, rows: Int, widthPx: Int, heightPx: Int) {}
        override suspend fun reconnectSession(sessionId: String, credentials: AuthCredentials?): TesshResult<Unit> =
            TesshResult.Success(Unit)
        override suspend fun closeSession(sessionId: String) {}
        override suspend fun closeAllSessions() {}
        override suspend fun executeCommand(
            host: HostConfig,
            endpoint: ResolvedEndpoint,
            credentials: AuthCredentials,
            command: String,
            settings: AppSettings
        ): TesshResult<String> = onExec(command)
        override suspend fun openLocalPortForward(
            host: HostConfig,
            endpoint: ResolvedEndpoint,
            credentials: AuthCredentials,
            remoteHost: String,
            remotePort: Int,
            settings: AppSettings
        ): TesshResult<SshTunnelHandle> = TesshResult.Failure(TesshError.Unknown("unused"))
        override fun markNetworkInterrupted() {}
    }

    private class FakeHostMonitorManager : HostMonitorManager {
        override val hostStatuses: StateFlow<Map<String, HostStatus>> = MutableStateFlow(emptyMap())
        override val hostTelemetry: StateFlow<Map<String, HostTelemetry>> = MutableStateFlow(emptyMap())
        override suspend fun refreshAllStatuses(hosts: List<HostConfig>, settings: AppSettings) {}
        override suspend fun probeHostTcp(host: HostConfig, settings: AppSettings): HostStatus = HostStatus.ONLINE
        override suspend fun fetchTelemetry(host: HostConfig, credentials: AuthCredentials?, settings: AppSettings): HostTelemetry =
            HostTelemetry()
        override fun setHostStatus(hostId: String, status: HostStatus) {}
        override fun startViewerTelemetryPolling(hostId: String, host: HostConfig, credentials: AuthCredentials?, settings: AppSettings) {}
        override fun stopViewerTelemetryPolling(hostId: String) {}
    }

    private class FakeSecureVault : SecureVault {
        override suspend fun storeHostPassword(hostId: String, password: CharArray) {}
        override suspend fun getHostPassword(hostId: String): CharArray = "secret".toCharArray()
        override suspend fun hasHostPassword(hostId: String): Boolean = true
        override suspend fun deleteHostPassword(hostId: String) {}
        override suspend fun storePrivateKey(alias: String, privateKeyBytes: ByteArray) {}
        override suspend fun getPrivateKey(alias: String): ByteArray? = null
        override suspend fun deletePrivateKey(alias: String) {}
    }

    private class FakeSshKeyRepository : SshKeyRepository {
        override fun observeKeys(): Flow<List<SshKeyRecord>> = flowOf(emptyList())
        override suspend fun getKeyById(keyId: String): SshKeyRecord? = null
        override suspend fun getPrivateKeyAlias(keyId: String): String? = null
        override suspend fun saveKey(record: SshKeyRecord, encryptedPrivateKeyAlias: String) {}
        override suspend fun deleteKey(keyId: String) {}
    }
}
