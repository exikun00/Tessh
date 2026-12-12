package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PowerControlUseCaseTest {

    private lateinit var hostRepo: FakeHostRepository
    private lateinit var settingsRepo: FakeSettingsRepository
    private lateinit var wolEngine: FakeWolEngine
    private lateinit var remotePowerEngine: FakeRemotePowerEngine
    private lateinit var monitor: FakeHostMonitorManager
    private lateinit var useCase: PowerControlUseCase

    @Before
    fun setUp() {
        hostRepo = FakeHostRepository()
        settingsRepo = FakeSettingsRepository(
            AppSettings(wolPort = 7, powerOnWaitTimeoutSec = 6)
        )
        wolEngine = FakeWolEngine()
        remotePowerEngine = FakeRemotePowerEngine()
        monitor = FakeHostMonitorManager()
        useCase = PowerControlUseCase(
            hostRepository = hostRepo,
            settingsRepository = settingsRepo,
            wolEngine = wolEngine,
            remotePowerEngine = remotePowerEngine,
            hostMonitorManager = monitor
        ).apply {
            pollIntervalMs = 1_000L
        }
    }

    @Test
    fun `physical host with invalid MAC returns InvalidMacAddress and resets status to STOPPED`() = runTest {
        hostRepo.saveHost(
            HostConfig(
                id = "phys-1",
                name = "Workstation",
                primaryIp = "192.168.1.30",
                hostType = HostType.WORKSTATION,
                parentHostOrMac = "NOT-A-MAC"
            )
        )

        val result = useCase("phys-1")

        assertEquals(TesshResult.Failure(TesshError.InvalidMacAddress), result)
        assertTrue(wolEngine.sentWolCalls.isEmpty())
        assertEquals(HostStatus.STOPPED, monitor.hostStatuses.value["phys-1"])
    }

    @Test
    fun `physical host sends WoL to configured port and polls until ONLINE`() = runTest {
        hostRepo.saveHost(
            HostConfig(
                id = "phys-2",
                name = "NAS",
                primaryIp = "192.168.1.40",
                hostType = HostType.PHYSICAL_SERVER,
                parentHostOrMac = "AA:BB:CC:11:22:33"
            )
        )
        monitor.probeResponses = ArrayDeque(
            listOf(HostStatus.STOPPED, HostStatus.STOPPED, HostStatus.ONLINE)
        )

        val result = useCase("phys-2")

        assertEquals(TesshResult.Success(Unit), result)
        assertEquals(listOf("AA:BB:CC:11:22:33" to 7), wolEngine.sentWolCalls)
        assertEquals(HostStatus.ONLINE, monitor.hostStatuses.value["phys-2"])
        assertEquals(listOf("phys-2"), monitor.fetchTelemetryCalls)
    }

    @Test
    fun `virtual host without parent hypervisor returns ParentHypervisorNotFound`() = runTest {
        hostRepo.saveHost(
            HostConfig(
                id = "vm-1",
                name = "Win11-VM",
                primaryIp = "192.168.1.101",
                hostType = HostType.QEMU_KVM,
                parentHostOrMac = ""
            )
        )

        val result = useCase("vm-1")

        assertEquals(TesshResult.Failure(TesshError.ParentHypervisorNotFound), result)
        assertTrue(remotePowerEngine.powerOnCalls.isEmpty())
        assertEquals(HostStatus.STOPPED, monitor.hostStatuses.value["vm-1"])
    }

    @Test
    fun `virtual host delegates to RemotePowerEngine and succeeds when host becomes ONLINE`() = runTest {
        hostRepo.saveHost(
            HostConfig(
                id = "vm-2",
                name = "Ubuntu-LXC",
                primaryIp = "192.168.1.102",
                hostType = HostType.LXC_CONTAINER,
                parentHostOrMac = "proxmox-01"
            )
        )
        monitor.probeResponses = ArrayDeque(listOf(HostStatus.STOPPED, HostStatus.ONLINE))

        val result = useCase("vm-2")

        assertEquals(TesshResult.Success(Unit), result)
        assertEquals(listOf("vm-2"), remotePowerEngine.powerOnCalls)
        assertEquals(HostStatus.ONLINE, monitor.hostStatuses.value["vm-2"])
    }

    @Test
    fun `timeout during post-power-on polling returns ConnectionTimeout and marks STOPPED`() = runTest {
        hostRepo.saveHost(
            HostConfig(
                id = "vm-3",
                name = "SlowVM",
                primaryIp = "192.168.1.103",
                hostType = HostType.PROXMOX_VE,
                parentHostOrMac = "proxmox-01"
            )
        )
        monitor.defaultProbeStatus = HostStatus.STOPPED

        val result = useCase("vm-3")

        assertEquals(TesshResult.Failure(TesshError.ConnectionTimeout), result)
        assertEquals(HostStatus.STOPPED, monitor.hostStatuses.value["vm-3"])
    }
}
