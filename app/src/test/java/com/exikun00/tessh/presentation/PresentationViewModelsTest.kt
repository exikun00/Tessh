package com.exikun00.tessh.presentation

import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.logic.TerminalInputMapper
import com.exikun00.tessh.domain.model.AlternativeAddress
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.ConnectionProtocol
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteKeyCombo
import com.exikun00.tessh.domain.model.SshSessionState
import com.exikun00.tessh.domain.model.SshSessionStatus
import com.exikun00.tessh.domain.model.TerminalKey
import com.exikun00.tessh.domain.model.TerminalScreenBuffer
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.model.ViewerSessionStatus
import com.exikun00.tessh.ui.terminal.dispatchConsoleInput
import com.exikun00.tessh.domain.usecase.ConnectHostUseCase
import com.exikun00.tessh.domain.usecase.DeleteHostUseCase
import com.exikun00.tessh.domain.usecase.FakeHostMonitorManager
import com.exikun00.tessh.domain.usecase.FakeHostRepository
import com.exikun00.tessh.domain.usecase.FakeKnownHostRepository
import com.exikun00.tessh.domain.usecase.FakeRemotePowerEngine
import com.exikun00.tessh.domain.usecase.FakeSecureVault
import com.exikun00.tessh.domain.usecase.FakeSessionServiceController
import com.exikun00.tessh.domain.usecase.FakeSettingsRepository
import com.exikun00.tessh.domain.usecase.FakeSnippetRepository
import com.exikun00.tessh.domain.usecase.FakeSshKeyRepository
import com.exikun00.tessh.domain.usecase.FakeSshSessionManager
import com.exikun00.tessh.domain.usecase.FakeViewerSessionManager
import com.exikun00.tessh.domain.usecase.FakeWolEngine
import com.exikun00.tessh.domain.usecase.PowerControlUseCase
import com.exikun00.tessh.domain.usecase.SaveHostUseCase
import com.exikun00.tessh.domain.usecase.SwitchHostRouteUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PresentationViewModelsTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var hostRepo: FakeHostRepository
    private lateinit var snippetRepo: FakeSnippetRepository
    private lateinit var keyRepo: FakeSshKeyRepository
    private lateinit var knownHostRepo: FakeKnownHostRepository
    private lateinit var settingsRepo: FakeSettingsRepository
    private lateinit var vault: FakeSecureVault
    private lateinit var sshManager: FakeSshSessionManager
    private lateinit var viewerManager: FakeViewerSessionManager
    private lateinit var monitor: FakeHostMonitorManager
    private lateinit var serviceController: FakeSessionServiceController
    private lateinit var coordinator: AppSessionCoordinator

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        hostRepo = FakeHostRepository(
            listOf(
                HostConfig(
                    id = "h1",
                    name = "Proxmox Main",
                    primaryIp = "192.168.1.10",
                    hostType = HostType.PROXMOX_VE,
                    authType = AuthType.PASSWORD,
                    primaryViewerUri = "spice://192.168.1.10:5900",
                    alternativeAddresses = listOf(
                        AlternativeAddress("a1", "Tailscale", "100.64.0.10", "spice://100.64.0.10:5900")
                    )
                ),
                HostConfig(
                    id = "h2",
                    name = "Workstation",
                    primaryIp = "192.168.1.25",
                    hostType = HostType.WORKSTATION,
                    authType = AuthType.PROMPT,
                    parentHostOrMac = "AA:BB:CC:11:22:33"
                )
            )
        )
        snippetRepo = FakeSnippetRepository()
        keyRepo = FakeSshKeyRepository()
        knownHostRepo = FakeKnownHostRepository(
            listOf(KnownHost("192.168.1.10:22", "ssh-ed25519", "SHA256:xyz", 1_000L))
        )
        settingsRepo = FakeSettingsRepository(AppSettings(autoStatusPollingEnabled = false))
        vault = FakeSecureVault()
        sshManager = FakeSshSessionManager()
        viewerManager = FakeViewerSessionManager()
        monitor = FakeHostMonitorManager().apply {
            setHostStatus("h1", HostStatus.ONLINE)
            setHostStatus("h2", HostStatus.STOPPED)
            setTelemetry("h1", HostTelemetry(cpuPercent = 32, ramUsedGb = 12.4, ramTotalGb = 32.0))
        }
        serviceController = FakeSessionServiceController()
        val connectHostUseCase = ConnectHostUseCase(
            hostRepository = hostRepo,
            sshKeyRepository = keyRepo,
            knownHostRepository = knownHostRepo,
            settingsRepository = settingsRepo,
            secureVault = vault,
            sshSessionManager = sshManager,
            viewerSessionManager = viewerManager
        )
        coordinator = AppSessionCoordinator(connectHostUseCase)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `HostsViewModel filters by search and chip and switches route immediately`() = runTest {
        val vm = HostsViewModel(
            hostRepository = hostRepo,
            sshKeyRepository = keyRepo,
            settingsRepository = settingsRepo,
            hostMonitorManager = monitor,
            switchHostRouteUseCase = SwitchHostRouteUseCase(hostRepo),
            powerControlUseCase = PowerControlUseCase(
                hostRepo, settingsRepo, FakeWolEngine(), FakeRemotePowerEngine(), monitor
            ),
            saveHostUseCase = SaveHostUseCase(hostRepo, vault),
            deleteHostUseCase = DeleteHostUseCase(hostRepo, vault),
            coordinator = coordinator
        )

        val collectJob = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.filteredHosts.size)

        vm.onFilterSelected(HostFilter.REMOTE_VIEWER)
        advanceUntilIdle()
        assertEquals(listOf("h1"), vm.uiState.value.filteredHosts.map { it.config.id })

        vm.onFilterSelected(HostFilter.ALL)
        vm.onSearchQueryChange("workstation")
        advanceUntilIdle()
        assertEquals(listOf("h2"), vm.uiState.value.filteredHosts.map { it.config.id })

        vm.onSearchQueryChange("")
        vm.selectRoute("h1", 0)
        advanceUntilIdle()
        val h1 = vm.uiState.value.allHosts.first { it.config.id == "h1" }
        assertEquals("100.64.0.10", h1.resolvedEndpoint.ip)
        assertEquals("spice://100.64.0.10:5900", h1.resolvedEndpoint.viewerUri)

        collectJob.cancel()
    }

    @Test
    fun `MainViewModel handles AuthPrompt flow, switches tab, and syncs ForegroundService count`() =
        runTest {
            val mainVm = MainViewModel(
                coordinator = coordinator,
                sshSessionManager = sshManager,
                viewerSessionManager = viewerManager,
                settingsRepository = settingsRepo,
                sessionServiceController = serviceController
            )
            val collectJob = backgroundScope.launch { mainVm.uiState.collect() }
            advanceUntilIdle()

            coordinator.connect("h2", ConnectionProtocol.SSH)
            advanceUntilIdle()

            assertNotNull(mainVm.uiState.value.authPrompt)
            assertEquals("h2", mainVm.uiState.value.authPrompt?.hostId)
            assertEquals(TesshTab.HOSTS, mainVm.uiState.value.selectedTab)

            mainVm.submitAuthPrompt("secret".toCharArray(), savePassword = false)
            advanceUntilIdle()

            assertEquals(null, mainVm.uiState.value.authPrompt)
            assertEquals(TesshTab.TERMINAL, mainVm.uiState.value.selectedTab)
            assertEquals(1, mainVm.uiState.value.activeSshSessionCount)
            assertTrue(serviceController.isServiceRunning.value)

            collectJob.cancel()
        }

    @Test
    fun `TerminalViewModel maps sticky CTRL + char and snippet commands cleanly`() = runTest {
        vault.storeHostPassword("h1", "pass".toCharArray())
        coordinator.connect("h1", ConnectionProtocol.SSH)
        advanceUntilIdle()

        val vm = TerminalViewModel(
            sshSessionManager = sshManager,
            snippetRepository = snippetRepo,
            settingsRepository = settingsRepo,
            inputMapper = TerminalInputMapper(),
            coordinator = coordinator
        )
        val collectJob = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertEquals(3, vm.uiState.value.snippets.size)
        vm.toggleCtrl()
        assertTrue(vm.uiState.value.stickyModifiers.ctrl)

        vm.onDirectCharInput('c')
        advanceUntilIdle()
        assertFalse(vm.uiState.value.stickyModifiers.ctrl)
        assertArrayEquals(byteArrayOf(0x03), sshManager.sentInputs.last().second)

        vm.onTerminalKeyPress(TerminalKey.ARROW_UP)
        advanceUntilIdle()
        assertArrayEquals("\u001b[A".toByteArray(), sshManager.sentInputs.last().second)

        vm.runSnippet(vm.uiState.value.snippets.last())
        advanceUntilIdle()
        assertArrayEquals("ls -la\n".toByteArray(), sshManager.sentInputs.last().second)

        val existingSessionId = vm.uiState.value.activeSessionId!!
        vm.reconnectActiveSession()
        advanceUntilIdle()
        assertEquals(listOf(existingSessionId to "password:pass"), sshManager.reconnectCalls)

        collectJob.cancel()
    }

    @Test
    fun `TerminalViewModel onPasteText sends single bracketed paste payload without splitting Enter or consuming modifiers`() =
        runTest {
            val sessionStateFlow = MutableStateFlow(
                mapOf(
                    "ssh-bracketed-1" to SshSessionState(
                        sessionId = "ssh-bracketed-1",
                        hostId = "h1",
                        hostName = "Proxmox Main",
                        sshUser = "root",
                        effectiveIp = "192.168.1.10",
                        sshPort = 22,
                        status = SshSessionStatus.CONNECTED,
                        screenBuffer = TerminalScreenBuffer(bracketedPasteMode = true)
                    )
                )
            )
            val delegatingManager = object : SshSessionManager by sshManager {
                override val sessions: StateFlow<Map<String, SshSessionState>> =
                    sessionStateFlow.asStateFlow()
            }

            val vm = TerminalViewModel(
                sshSessionManager = delegatingManager,
                snippetRepository = snippetRepo,
                settingsRepository = settingsRepo,
                inputMapper = TerminalInputMapper(),
                coordinator = coordinator
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect() }
            advanceUntilIdle()

            // Activate a sticky modifier and verify paste does NOT consume it
            vm.toggleCtrl()
            assertTrue(vm.uiState.value.stickyModifiers.ctrl)

            val multilinePrompt = "Paso 1: analiza los logs\r\nPaso 2: explica la causa\r\nPaso 3: propone solución"
            vm.onPasteText(multilinePrompt)
            advanceUntilIdle()

            assertEquals(1, sshManager.sentInputs.size)
            assertEquals("ssh-bracketed-1", sshManager.sentInputs.single().first)
            assertEquals(
                "\u001B[200~Paso 1: analiza los logs\nPaso 2: explica la causa\nPaso 3: propone solución\u001B[201~",
                String(sshManager.sentInputs.single().second, Charsets.UTF_8)
            )
            assertTrue(vm.uiState.value.stickyModifiers.ctrl)

            // When shell disables ?2004h, paste sends direct UTF-8 without trailing newline
            sessionStateFlow.update { current ->
                val active = current.getValue("ssh-bracketed-1")
                current + ("ssh-bracketed-1" to active.copy(screenBuffer = TerminalScreenBuffer(bracketedPasteMode = false)))
            }
            advanceUntilIdle()

            vm.onPasteText("echo uno\r\necho dos\r\n")
            advanceUntilIdle()

            assertEquals(2, sshManager.sentInputs.size)
            assertEquals(
                "echo uno\necho dos",
                String(sshManager.sentInputs.last().second, Charsets.UTF_8)
            )

            collectJob.cancel()
        }

    @Test
    fun `dispatchConsoleInput routes single Enter, multiline paste, long paste, and short typing accurately`() {
        val directTexts = mutableListOf<String>()
        val pressedKeys = mutableListOf<TerminalKey>()
        val pastedTexts = mutableListOf<String>()

        dispatchConsoleInput("\n", directTexts::add, pressedKeys::add, pastedTexts::add)
        dispatchConsoleInput("\r\n", directTexts::add, pressedKeys::add, pastedTexts::add)
        assertEquals(listOf(TerminalKey.ENTER, TerminalKey.ENTER), pressedKeys)
        assertTrue(pastedTexts.isEmpty())

        val multiline = "line one\nline two\nline three"
        dispatchConsoleInput(multiline, directTexts::add, pressedKeys::add, pastedTexts::add)
        assertEquals(listOf(multiline), pastedTexts)
        assertEquals(2, pressedKeys.size)

        val longSingleLine = "this-is-a-long-pasted-token-over-24-chars"
        dispatchConsoleInput(longSingleLine, directTexts::add, pressedKeys::add, pastedTexts::add)
        assertEquals(listOf(multiline, longSingleLine), pastedTexts)

        dispatchConsoleInput("ls\t-la", directTexts::add, pressedKeys::add, pastedTexts::add)
        assertEquals(listOf("ls", "-la"), directTexts)
        assertEquals(listOf(TerminalKey.ENTER, TerminalKey.ENTER, TerminalKey.TAB), pressedKeys)
    }

    @Test
    fun `RemoteViewerViewModel manages sticky ribbon modifiers, modes, telemetry, and fullscreen`() =
        runTest {
            vault.storeHostPassword("h1", "pass".toCharArray())
            coordinator.connect("h1", ConnectionProtocol.VIEWER)
            advanceUntilIdle()

            val vm = RemoteViewerViewModel(
                viewerSessionManager = viewerManager,
                hostRepository = hostRepo,
                hostMonitorManager = monitor,
                settingsRepository = settingsRepo,
                coordinator = coordinator
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect() }
            advanceUntilIdle()

            assertEquals(1, vm.uiState.value.sessions.size)
            assertEquals(32, vm.uiState.value.activeSession?.telemetry?.cpuPercent)

            vm.toggleInputMode()
            advanceUntilIdle()
            assertEquals(RemoteInputMode.DIRECT, vm.uiState.value.activeSession?.inputMode)

            vm.toggleScaleMode()
            advanceUntilIdle()
            assertEquals(ViewerScaleMode.NATIVE_1_TO_1, vm.uiState.value.activeSession?.scaleMode)

            vm.toggleKeyboard()
            vm.toggleRibbonModifier(RemoteKeyCode.CTRL)
            vm.sendRibbonKey(RemoteKeyCode.TAB)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.activeRibbonModifiers.isEmpty())
            assertEquals(setOf(RemoteKeyCode.CTRL), viewerManager.sentKeyTaps.last().third)

            vm.sendKeyCombo(RemoteKeyCombo.CTRL_ALT_DEL)
            advanceUntilIdle()
            assertEquals(RemoteKeyCombo.CTRL_ALT_DEL, viewerManager.sentCombos.last().second)

            vm.enterFullscreen()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isFullscreen)
            vm.toggleFullscreenControls()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isFullscreenControlsVisible)

            // Reconnecting a DISCONNECTED viewer session closes dead session and opens a fresh one
            val initialSessionId = vm.uiState.value.activeSessionId!!
            viewerManager.setSessionStatus(initialSessionId, ViewerSessionStatus.DISCONNECTED)
            advanceUntilIdle()
            vm.openHostInViewer("h1")
            advanceUntilIdle()
            assertEquals(1, viewerManager.closeCallCount)
            assertEquals(2, viewerManager.openCallCount)

            collectJob.cancel()
        }

    @Test
    fun `HostsViewModel saveHost updates probed status when autoStatusPollingEnabled`() = runTest {
        settingsRepo.updateSettings { it.copy(autoStatusPollingEnabled = true) }
        monitor.defaultProbeStatus = HostStatus.ONLINE
        val vm = HostsViewModel(
            hostRepository = hostRepo,
            sshKeyRepository = keyRepo,
            settingsRepository = settingsRepo,
            hostMonitorManager = monitor,
            switchHostRouteUseCase = SwitchHostRouteUseCase(hostRepo),
            powerControlUseCase = PowerControlUseCase(
                hostRepo, settingsRepo, FakeWolEngine(), FakeRemotePowerEngine(), monitor
            ),
            saveHostUseCase = SaveHostUseCase(hostRepo, vault),
            deleteHostUseCase = DeleteHostUseCase(hostRepo, vault),
            coordinator = coordinator
        )
        val collectJob = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.saveHost(
            HostConfig(
                id = "h-new",
                name = "Fresh Host",
                primaryIp = "192.168.1.99",
                hostType = HostType.PHYSICAL_SERVER
            )
        )
        advanceUntilIdle()

        assertEquals(HostStatus.ONLINE, monitor.hostStatuses.value["h-new"])
        collectJob.cancel()
    }

    @Test
    fun `SettingsViewModel updates individual settings, clears known hosts, and resets defaults`() =
        runTest {
            val vm = SettingsViewModel(
                settingsRepository = settingsRepo,
                knownHostRepository = knownHostRepo,
                coordinator = coordinator
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect() }
            advanceUntilIdle()

            vm.setConnectionTimeoutSec(25)
            vm.setTerminalFontSizeSp(16)
            vm.setRequireBiometricForCredentials(true)
            advanceUntilIdle()

            assertEquals(25, vm.uiState.value.settings.connectionTimeoutSec)
            assertEquals(16, vm.uiState.value.settings.terminalFontSizeSp)
            assertTrue(vm.uiState.value.settings.requireBiometricForCredentials)

            vm.confirmClearKnownHosts()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.knownHosts.isEmpty())

            vm.confirmResetDefaults()
            advanceUntilIdle()
            assertEquals(AppSettings(), vm.uiState.value.settings)

            // Terminal font size supports widened 8..24 sp range
            vm.setTerminalFontSizeSp(4)
            advanceUntilIdle()
            assertEquals(AppSettings.MIN_TERMINAL_FONT_SIZE_SP, vm.uiState.value.settings.terminalFontSizeSp)
            vm.setTerminalFontSizeSp(32)
            advanceUntilIdle()
            assertEquals(AppSettings.MAX_TERMINAL_FONT_SIZE_SP, vm.uiState.value.settings.terminalFontSizeSp)

            collectJob.cancel()
        }

    @Test
    fun `TerminalViewModel persists pinch-to-zoom font size within 8 to 24 sp range`() = runTest {
        val vm = TerminalViewModel(
            sshSessionManager = sshManager,
            snippetRepository = snippetRepo,
            settingsRepository = settingsRepo,
            inputMapper = TerminalInputMapper(),
            coordinator = coordinator
        )
        val collectJob = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.setFontSizeSp(22)
        advanceUntilIdle()
        assertEquals(22, vm.uiState.value.fontSizeSp)

        vm.setFontSizeSp(5)
        advanceUntilIdle()
        assertEquals(8, vm.uiState.value.fontSizeSp)

        vm.setFontSizeSp(40)
        advanceUntilIdle()
        assertEquals(24, vm.uiState.value.fontSizeSp)

        collectJob.cancel()
    }

    @Test
    fun `RemoteViewerViewModel dispatches hardware keyboard combos even when soft keyboard is closed`() =
        runTest {
            vault.storeHostPassword("h1", "pass".toCharArray())
            coordinator.connect("h1", ConnectionProtocol.VIEWER)
            advanceUntilIdle()

            val vm = RemoteViewerViewModel(
                viewerSessionManager = viewerManager,
                hostRepository = hostRepo,
                hostMonitorManager = monitor,
                settingsRepository = settingsRepo,
                coordinator = coordinator
            )
            val collectJob = backgroundScope.launch { vm.uiState.collect() }
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isKeyboardVisible)

            vm.sendHardwareKeyTap(RemoteKeyCode.TAB, setOf(RemoteKeyCode.ALT))
            advanceUntilIdle()
            assertEquals(RemoteKeyCode.TAB, viewerManager.sentKeyTaps.last().second)
            assertEquals(setOf(RemoteKeyCode.ALT), viewerManager.sentKeyTaps.last().third)

            vm.sendHardwareTextWithModifiers("c", setOf(RemoteKeyCode.CTRL))
            advanceUntilIdle()
            assertEquals("c", viewerManager.sentTexts.last().second)

            collectJob.cancel()
        }
}
