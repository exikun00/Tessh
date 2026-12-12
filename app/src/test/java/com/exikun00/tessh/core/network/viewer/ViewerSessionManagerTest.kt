package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.SessionServiceController
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.SshTunnelHandle
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.SshSessionState
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerProtocol
import com.exikun00.tessh.domain.model.ViewerSessionStatus
import com.exikun00.tessh.domain.repository.SettingsRepository
import dagger.Lazy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerSessionManagerTest {

    @Test
    fun openSession_rejectsUnsupportedViewerScheme() = runBlocking {
        val manager = createManager()
        val host = sampleHost(viewerUri = "rdp://10.0.0.5:3389")
        val endpoint = ResolvedEndpoint("10.0.0.5", 22, "rdp://10.0.0.5:3389")

        val result = manager.openSession(
            host = host,
            endpoint = endpoint,
            credentials = AuthCredentials.None,
            settings = AppSettings()
        )

        assertTrue(result is TesshResult.Failure)
        assertEquals(TesshError.UnsupportedViewerScheme, result.errorOrNull())
    }

    @Test
    fun openSession_loopbackUriOpensAutomaticSshTunnelThroughParentHypervisorAndCleansUpOnClose() =
        runBlocking {
            val fakeSsh = FakeSshSessionManager()
            val fakeService = FakeSessionServiceController()
            val createdClients = mutableListOf<FakeRemoteDisplaySession>()
            val manager = createManager(
                sshManager = fakeSsh,
                serviceController = fakeService,
                clientFactory = object : RemoteDisplayClientFactory {
                    override fun createForUri(viewerUri: String) =
                        TesshResult.Success(createForProtocol(ViewerProtocol.VNC))

                    override fun createForProtocol(protocol: ViewerProtocol): RemoteDisplaySession =
                        FakeRemoteDisplaySession(protocol).also { createdClients += it }
                }
            )

            val hypervisor = HostConfig(
                id = "pve-1",
                name = "Proxmox-01",
                primaryIp = "10.0.0.10",
                hostType = HostType.PHYSICAL_SERVER
            )
            val vm = sampleHost(
                id = "vm-101",
                type = HostType.QEMU_KVM,
                viewerUri = "vnc://127.0.0.1:5901"
            )
            val endpoint = ResolvedEndpoint("10.0.0.101", 22, "vnc://127.0.0.1:5901")

            val result = manager.openSession(
                host = vm,
                endpoint = endpoint,
                credentials = AuthCredentials.Password("vm-pass".toCharArray()),
                settings = AppSettings(autoSshTunnelForViewer = true),
                parentHost = hypervisor,
                parentCredentials = AuthCredentials.Password("pve-pass".toCharArray())
            )

            assertTrue(result is TesshResult.Success)
            val sessionId = result.getOrNull()!!
            assertEquals("pve-1", fakeSsh.lastTunnelHost?.id)
            assertEquals("127.0.0.1", fakeSsh.lastTunnelRemoteHost)
            assertEquals(5901, fakeSsh.lastTunnelRemotePort)
            assertEquals("127.0.0.1", createdClients.single().lastConfig?.host)
            assertEquals(fakeSsh.lastTunnelHandle?.localPort, createdClients.single().lastConfig?.port)
            assertTrue(manager.sessions.value[sessionId]!!.isTunneled)
            assertEquals(1, fakeService.lastViewerCount)

            manager.closeSession(sessionId)
            assertTrue(fakeSsh.lastTunnelHandle!!.closed)
            assertTrue(createdClients.single().closed)
            assertEquals(0, fakeService.lastViewerCount)
            assertTrue(manager.sessions.value.isEmpty())
        }

    @Test
    fun openSession_directFailureFallsBackToSshTunnelWhenEnabled() = runBlocking {
        val fakeSsh = FakeSshSessionManager()
        var attempt = 0
        val manager = createManager(
            sshManager = fakeSsh,
            clientFactory = object : RemoteDisplayClientFactory {
                override fun createForUri(viewerUri: String) =
                    TesshResult.Success(createForProtocol(ViewerProtocol.VNC))

                override fun createForProtocol(protocol: ViewerProtocol): RemoteDisplaySession {
                    attempt++
                    val shouldFail = attempt == 1
                    return FakeRemoteDisplaySession(
                        protocol = protocol,
                        connectResult = if (shouldFail) {
                            TesshResult.Failure(TesshError.HostUnreachable)
                        } else {
                            TesshResult.Success(Unit)
                        }
                    )
                }
            }
        )

        val host = sampleHost(viewerUri = "vnc://10.0.0.50:5900")
        val endpoint = ResolvedEndpoint("10.0.0.50", 22, "vnc://10.0.0.50:5900")

        val result = manager.openSession(
            host = host,
            endpoint = endpoint,
            credentials = AuthCredentials.Password("secret".toCharArray()),
            settings = AppSettings(autoSshTunnelForViewer = true)
        )

        assertTrue(result is TesshResult.Success)
        val sessionId = result.getOrNull()!!
        assertEquals(2, attempt)
        assertTrue(manager.sessions.value[sessionId]!!.isTunneled)
        assertEquals("127.0.0.1", fakeSsh.lastTunnelRemoteHost)
        assertEquals(5900, fakeSsh.lastTunnelRemotePort)
    }

    @Test
    fun multiSession_pausesBackgroundTabAndResumesActiveTab() = runBlocking {
        val created = mutableListOf<FakeRemoteDisplaySession>()
        val manager = createManager(
            clientFactory = object : RemoteDisplayClientFactory {
                override fun createForUri(viewerUri: String) =
                    TesshResult.Success(createForProtocol(ViewerProtocol.VNC))

                override fun createForProtocol(protocol: ViewerProtocol): RemoteDisplaySession =
                    FakeRemoteDisplaySession(protocol).also { created += it }
            }
        )

        val s1 = manager.openSession(
            host = sampleHost(id = "h1", viewerUri = "vnc://10.0.0.1:5900"),
            endpoint = ResolvedEndpoint("10.0.0.1", 22, "vnc://10.0.0.1:5900"),
            credentials = AuthCredentials.None,
            settings = AppSettings(autoSshTunnelForViewer = false)
        ).getOrNull()!!

        val s2 = manager.openSession(
            host = sampleHost(id = "h2", viewerUri = "vnc://10.0.0.2:5900"),
            endpoint = ResolvedEndpoint("10.0.0.2", 22, "vnc://10.0.0.2:5900"),
            credentials = AuthCredentials.None,
            settings = AppSettings(autoSshTunnelForViewer = false)
        ).getOrNull()!!

        // Opening s2 pauses s1 and keeps s2 active
        assertTrue(created[0].isPausedState)
        assertFalse(created[1].isPausedState)
        assertTrue(manager.sessions.value[s1]!!.isPaused)
        assertFalse(manager.sessions.value[s2]!!.isPaused)

        // Switching back to s1 pauses s2
        manager.setActiveSession(s1)
        assertFalse(created[0].isPausedState)
        assertTrue(created[1].isPausedState)

        // Network interruption marks active sessions RECONNECTING
        manager.markNetworkInterrupted()
        assertEquals(ViewerSessionStatus.RECONNECTING, manager.sessions.value[s1]!!.status)
        assertEquals(ViewerSessionStatus.RECONNECTING, manager.sessions.value[s2]!!.status)
    }

    @Test
    fun spiceDisplayClient_delegatesToPureKotlinClientWhenNativeLibraryIsAbsent() = runBlocking {
        val unavailableBridge = object : SpiceNativeBridge {
            override val isNativeLibraryLoaded = false
            override val loadErrorMessage = "libspice-client-glib-2.0.so not found"
            override fun createSession(
                host: String,
                port: Int,
                password: CharArray?,
                timeoutSec: Int,
                callback: SpiceNativeCallback
            ) = 0L
            override fun connect(nativeHandle: Long) = JniSpiceNativeBridge.ERR_NATIVE_UNAVAILABLE
            override fun setDisplayPaused(nativeHandle: Long, paused: Boolean) {}
            override fun requestDisplayUpdate(nativeHandle: Long) {}
            override fun sendPointerPosition(nativeHandle: Long, x: Int, y: Int, buttonMask: Int) {}
            override fun sendKeyScancode(nativeHandle: Long, xtScancode: Int, pressed: Boolean) {}
            override fun sendVdagentClipboard(nativeHandle: Long, text: String) {}
            override fun disconnect(nativeHandle: Long) {}
            override fun destroySession(nativeHandle: Long) {}
        }

        val fakePureSession = FakeRemoteDisplaySession(ViewerProtocol.SPICE)
        val spiceClient = SpiceDisplayClient(
            nativeBridge = unavailableBridge,
            ioDispatcher = Dispatchers.Unconfined,
            pureClientFactory = { fakePureSession }
        )
        var connectedDesktop: String? = null
        val result = spiceClient.connect(
            config = RemoteDisplayConfig(
                host = "10.0.0.10",
                port = 61000,
                protocol = ViewerProtocol.SPICE,
                effectiveUri = "spice+tls://10.0.0.10:61000",
                useTls = true
            ),
            callbacks = object : RemoteDisplayCallbacks {
                override fun onConnected(width: Int, height: Int, desktopName: String) {
                    connectedDesktop = desktopName
                }
                override fun onFramebufferUpdate(
                    frameBuffer: com.exikun00.tessh.domain.model.ViewerFrameBuffer
                ) {}
                override fun onDesktopSizeChanged(width: Int, height: Int) {}
                override fun onRemoteClipboard(text: String) {}
                override fun onDisconnected(error: TesshError?) {}
                override fun onError(error: TesshError) {}
            }
        )

        assertTrue(result is TesshResult.Success)
        assertTrue(spiceClient.isConnected)
        assertEquals("10.0.0.10", connectedDesktop)
        assertEquals(true, fakePureSession.lastConfig?.useTls)
        spiceClient.setPaused(true)
        assertTrue(fakePureSession.isPausedState)
        spiceClient.close()
        assertTrue(fakePureSession.closed)
        assertFalse(spiceClient.isConnected)
    }

    @Test
    fun openSession_propagatesSpiceTlsAndUriPasswordAndClearsSecrets() = runBlocking {
        val fakeSsh = FakeSshSessionManager()
        val capturedPasswords = mutableListOf<String?>()
        val capturedConfigs = mutableListOf<RemoteDisplayConfig>()
        val manager = createManager(
            sshManager = fakeSsh,
            clientFactory = object : RemoteDisplayClientFactory {
                override fun createForUri(viewerUri: String) =
                    TesshResult.Success(createForProtocol(ViewerProtocol.SPICE))

                override fun createForProtocol(protocol: ViewerProtocol): RemoteDisplaySession =
                    object : FakeRemoteDisplaySession(protocol) {
                        override suspend fun connect(
                            config: RemoteDisplayConfig,
                            callbacks: RemoteDisplayCallbacks
                        ): TesshResult<Unit> {
                            capturedConfigs += config
                            capturedPasswords += config.password?.let { String(it) }
                            return super.connect(config, callbacks)
                        }
                    }
            }
        )

        // 1. Direct spice+tls:// with URL-encoded password and non-password SSH credentials
        val directResult = manager.openSession(
            host = sampleHost(id = "pve-direct", viewerUri = "spice+tls://10.0.0.20:61000?password=pve%20ticket"),
            endpoint = ResolvedEndpoint("10.0.0.20", 22, "spice+tls://10.0.0.20:61000?password=pve%20ticket"),
            credentials = AuthCredentials.None,
            settings = AppSettings(autoSshTunnelForViewer = false)
        )
        assertTrue(directResult is TesshResult.Success)
        assertTrue(capturedConfigs[0].useTls)
        assertEquals(61000, capturedConfigs[0].port)
        assertEquals("pve ticket", capturedPasswords[0])
        assertTrue(capturedConfigs[0].password!!.all { it == '\u0000' })

        // 2. Tunneled loopback spice+tls:// with default TLS port 5901
        val tunneledResult = manager.openSession(
            host = sampleHost(id = "pve-tunnel", viewerUri = "spice+tls://127.0.0.1?password=tunpass"),
            endpoint = ResolvedEndpoint("10.0.0.20", 22, "spice+tls://127.0.0.1?password=tunpass"),
            credentials = AuthCredentials.Password("sshpass".toCharArray()),
            settings = AppSettings(autoSshTunnelForViewer = true)
        )
        assertTrue(tunneledResult is TesshResult.Success)
        assertTrue(capturedConfigs[1].useTls)
        assertTrue(capturedConfigs[1].isTunneled)
        assertEquals(5901, fakeSsh.lastTunnelRemotePort)
        assertEquals("tunpass", capturedPasswords[1])
        assertTrue(capturedConfigs[1].password!!.all { it == '\u0000' })
    }

    private fun createManager(
        sshManager: SshSessionManager = FakeSshSessionManager(),
        serviceController: SessionServiceController = FakeSessionServiceController(),
        clientFactory: RemoteDisplayClientFactory = object : RemoteDisplayClientFactory {
            override fun createForUri(viewerUri: String) =
                TesshResult.Success(createForProtocol(ViewerProtocol.VNC))

            override fun createForProtocol(protocol: ViewerProtocol): RemoteDisplaySession =
                FakeRemoteDisplaySession(protocol)
        }
    ): ViewerSessionManagerImpl = ViewerSessionManagerImpl(
        clientFactory = clientFactory,
        inputController = RemoteInputController(),
        sshSessionManager = Lazy { sshManager },
        sessionServiceController = serviceController,
        settingsRepository = FakeSettingsRepository(),
        hostMonitorManager = Lazy { FakeHostMonitorManager() },
        ioDispatcher = Dispatchers.Unconfined
    )

    private fun sampleHost(
        id: String = "host-1",
        type: HostType = HostType.PHYSICAL_SERVER,
        viewerUri: String = "vnc://10.0.0.1:5900"
    ) = HostConfig(
        id = id,
        name = "Host $id",
        primaryIp = "10.0.0.1",
        hostType = type,
        primaryViewerUri = viewerUri
    )

    private open class FakeRemoteDisplaySession(
        override val protocol: ViewerProtocol,
        private val connectResult: TesshResult<Unit> = TesshResult.Success(Unit)
    ) : RemoteDisplaySession {
        override var isConnected: Boolean = false
        var lastConfig: RemoteDisplayConfig? = null
        var isPausedState: Boolean = false
        var closed: Boolean = false

        override suspend fun connect(
            config: RemoteDisplayConfig,
            callbacks: RemoteDisplayCallbacks
        ): TesshResult<Unit> {
            lastConfig = config
            if (connectResult is TesshResult.Success) {
                isConnected = true
                callbacks.onConnected(1280, 720, config.host)
            }
            return connectResult
        }

        override fun setPaused(paused: Boolean) {
            this.isPausedState = paused
        }

        override suspend fun requestFullUpdate() {}
        override suspend fun sendPointerEvent(x: Int, y: Int, buttonMask: Int) {}
        override suspend fun sendKeyEvent(
            keyCode: RemoteKeyCode?,
            keySym: Int,
            xtScancode: Int,
            pressed: Boolean
        ) {}
        override suspend fun sendKeySym(keySym: Int, pressed: Boolean) {}
        override suspend fun sendXtScancode(scancode: Int, pressed: Boolean) {}
        override suspend fun sendClientClipboard(text: String) {}
        override fun close() {
            closed = true
            isConnected = false
        }
    }

    private class FakeTunnelHandle(override val localPort: Int = 45901) : SshTunnelHandle {
        var closed: Boolean = false
        override fun close() {
            closed = true
        }
    }

    private class FakeSshSessionManager : SshSessionManager {
        override val sessions: StateFlow<Map<String, SshSessionState>> = MutableStateFlow(emptyMap())
        var lastTunnelHost: HostConfig? = null
        var lastTunnelRemoteHost: String? = null
        var lastTunnelRemotePort: Int = 0
        var lastTunnelHandle: FakeTunnelHandle? = null

        override suspend fun openSession(
            host: HostConfig,
            endpoint: ResolvedEndpoint,
            credentials: AuthCredentials,
            settings: AppSettings,
            acceptNewHostKey: Boolean
        ) = TesshResult.Failure(TesshError.Unknown("unused"))

        override suspend fun sendInput(sessionId: String, bytes: ByteArray) {}
        override suspend fun sendText(sessionId: String, text: String) {}
        override suspend fun sendSnippet(sessionId: String, snippet: CommandSnippet) {}
        override suspend fun resizeTerminal(
            sessionId: String,
            cols: Int,
            rows: Int,
            widthPx: Int,
            heightPx: Int
        ) {}
        override suspend fun reconnectSession(sessionId: String, credentials: AuthCredentials?) =
            TesshResult.Success(Unit)
        override suspend fun closeSession(sessionId: String) {}
        override suspend fun closeAllSessions() {}
        override suspend fun executeCommand(
            host: HostConfig,
            endpoint: ResolvedEndpoint,
            credentials: AuthCredentials,
            command: String,
            settings: AppSettings
        ) = TesshResult.Success("")

        override suspend fun openLocalPortForward(
            host: HostConfig,
            endpoint: ResolvedEndpoint,
            credentials: AuthCredentials,
            remoteHost: String,
            remotePort: Int,
            settings: AppSettings
        ): TesshResult<SshTunnelHandle> {
            lastTunnelHost = host
            lastTunnelRemoteHost = remoteHost
            lastTunnelRemotePort = remotePort
            val handle = FakeTunnelHandle()
            lastTunnelHandle = handle
            return TesshResult.Success(handle)
        }

        override fun markNetworkInterrupted() {}
    }

    private class FakeSessionServiceController : SessionServiceController {
        override val isServiceRunning = MutableStateFlow(false)
        var lastSshCount = 0
        var lastViewerCount = 0

        override fun onActiveSessionsChanged(
            sshCount: Int,
            viewerCount: Int,
            keepInBackground: Boolean
        ) {
            lastSshCount = sshCount
            lastViewerCount = viewerCount
            isServiceRunning.value = (sshCount + viewerCount) > 0 && keepInBackground
        }

        override fun stopService() {
            isServiceRunning.value = false
        }
    }

    private class FakeSettingsRepository : SettingsRepository {
        private val flow = MutableStateFlow(AppSettings())
        override fun observeSettings(): Flow<AppSettings> = flow
        override suspend fun getSettings(): AppSettings = flow.value
        override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
            flow.value = transform(flow.value)
        }
        override suspend fun resetToDefaults() {
            flow.value = AppSettings()
        }
    }

    private class FakeHostMonitorManager : HostMonitorManager {
        override val hostStatuses = MutableStateFlow<Map<String, HostStatus>>(emptyMap())
        override val hostTelemetry = MutableStateFlow<Map<String, HostTelemetry>>(emptyMap())
        override suspend fun refreshAllStatuses(hosts: List<HostConfig>, settings: AppSettings) {}
        override suspend fun probeHostTcp(host: HostConfig, settings: AppSettings) = HostStatus.ONLINE
        override suspend fun fetchTelemetry(
            host: HostConfig,
            credentials: AuthCredentials?,
            settings: AppSettings
        ) = HostTelemetry()
        override fun setHostStatus(hostId: String, status: HostStatus) {}
        override fun startViewerTelemetryPolling(
            hostId: String,
            host: HostConfig,
            credentials: AuthCredentials?,
            settings: AppSettings
        ) {}
        override fun stopViewerTelemetryPolling(hostId: String) {}
    }
}
