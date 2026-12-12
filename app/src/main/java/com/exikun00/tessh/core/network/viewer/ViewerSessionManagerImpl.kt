package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.SessionServiceController
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.SshTunnelHandle
import com.exikun00.tessh.domain.engine.ViewerSessionManager
import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteKeyCombo
import com.exikun00.tessh.domain.model.RemoteMouseAction
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerProtocol
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.model.ViewerSessionState
import com.exikun00.tessh.domain.model.ViewerSessionStatus
import com.exikun00.tessh.domain.repository.SettingsRepository
import dagger.Lazy
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class ViewerSessionManagerImpl internal constructor(
    private val clientFactory: RemoteDisplayClientFactory,
    private val inputController: RemoteInputController,
    private val sshSessionManager: Lazy<SshSessionManager>,
    private val sessionServiceController: SessionServiceController,
    private val settingsRepository: SettingsRepository,
    private val hostMonitorManager: Lazy<HostMonitorManager>,
    private val ioDispatcher: CoroutineDispatcher
) : ViewerSessionManager {

    @Inject
    constructor(
        clientFactory: RemoteDisplayClientFactory,
        inputController: RemoteInputController,
        sshSessionManager: Lazy<SshSessionManager>,
        sessionServiceController: SessionServiceController,
        settingsRepository: SettingsRepository,
        hostMonitorManager: Lazy<HostMonitorManager>
    ) : this(
        clientFactory = clientFactory,
        inputController = inputController,
        sshSessionManager = sshSessionManager,
        sessionServiceController = sessionServiceController,
        settingsRepository = settingsRepository,
        hostMonitorManager = hostMonitorManager,
        ioDispatcher = Dispatchers.IO
    )

    private data class ActiveViewerSession(
        val sessionId: String,
        val hostId: String,
        val protocol: ViewerProtocol,
        val displaySession: RemoteDisplaySession,
        val tunnelHandle: SshTunnelHandle?,
        val frameBufferFlow: MutableStateFlow<ViewerFrameBuffer?>,
        val pointerChannel: Channel<Pair<Int, Int>>,
        val pointerJob: Job,
        val telemetryCredentials: AuthCredentials?
    )

    private val managerScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val sessionMutex = Mutex()
    private val activeSessions = ConcurrentHashMap<String, ActiveViewerSession>()
    private val frameBufferFlows = ConcurrentHashMap<String, MutableStateFlow<ViewerFrameBuffer?>>()

    private val _sessions = MutableStateFlow<Map<String, ViewerSessionState>>(emptyMap())
    override val sessions: StateFlow<Map<String, ViewerSessionState>> = _sessions.asStateFlow()

    private val _remoteClipboard = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 16)

    @Volatile
    private var latestSettings: AppSettings = AppSettings()

    @Volatile
    private var activeSessionId: String? = null

    private val observersStarted = AtomicBoolean(false)

    private fun ensureObserversStarted() {
        if (!observersStarted.compareAndSet(false, true)) return
        managerScope.launch {
            settingsRepository.observeSettings().collect { updated ->
                latestSettings = updated
            }
        }
        managerScope.launch {
            hostMonitorManager.get().hostTelemetry.collect { telemetryMap ->
                if (activeSessions.isEmpty()) return@collect
                _sessions.update { current ->
                    var changed = false
                    val updated = current.mapValues { (_, state) ->
                        val nextTelemetry = telemetryMap[state.hostId]
                        if (nextTelemetry != null && nextTelemetry != state.telemetry) {
                            changed = true
                            state.copy(telemetry = nextTelemetry)
                        } else {
                            state
                        }
                    }
                    if (changed) updated else current
                }
            }
        }
    }

    override fun observeFrameBuffer(sessionId: String): StateFlow<ViewerFrameBuffer?> {
        return frameBufferFlows.computeIfAbsent(sessionId) { MutableStateFlow(null) }.asStateFlow()
    }

    override fun getSessionTelemetryCredentials(sessionId: String): AuthCredentials? {
        val creds = activeSessions[sessionId]?.telemetryCredentials ?: return null
        return copyCredentials(creds)
    }

    override suspend fun openSession(
        host: HostConfig,
        endpoint: ResolvedEndpoint,
        credentials: AuthCredentials,
        settings: AppSettings,
        parentHost: HostConfig?,
        parentCredentials: AuthCredentials?
    ): TesshResult<String> {
        ensureObserversStarted()
        latestSettings = settings

        val effectiveUri = endpoint.viewerUri.trim()
        val protocol = EndpointResolver.parseViewerScheme(effectiveUri)
            ?: return TesshResult.Failure(TesshError.UnsupportedViewerScheme)
        val (targetHost, targetPort) = EndpointResolver.parseViewerHostAndPort(effectiveUri)
            ?: return TesshResult.Failure(TesshError.UnsupportedViewerScheme)
        val useTls = EndpointResolver.isSpiceTlsUri(effectiveUri)

        val sessionId = UUID.randomUUID().toString()
        val fbFlow = frameBufferFlows.computeIfAbsent(sessionId) { MutableStateFlow(null) }
        val callbacks = createCallbacks(sessionId, fbFlow)

        // Register connecting state immediately so UI reflects connection progress
        val initialState = ViewerSessionState(
            sessionId = sessionId,
            hostId = host.id,
            hostName = host.name,
            effectiveUri = effectiveUri,
            protocol = protocol,
            status = ViewerSessionStatus.CONNECTING,
            inputMode = settings.defaultInputMode,
            scaleMode = settings.defaultScalingMode,
            cursorX = 0.5f,
            cursorY = 0.5f,
            isTunneled = false,
            isPaused = false,
            telemetry = hostMonitorManager.get().hostTelemetry.value[host.id]
                ?: com.exikun00.tessh.domain.model.HostTelemetry()
        )
        _sessions.update { it + (sessionId to initialState) }

        val uriPasswordChars = EndpointResolver.parseViewerPassword(effectiveUri)
            ?.takeIf { it.isNotEmpty() }
            ?.toCharArray()
        val viewerPassword = uriPasswordChars
            ?: (credentials as? AuthCredentials.Password)?.password?.copyOf()
        var tunnelHandle: SshTunnelHandle? = null
        var displaySession: RemoteDisplaySession? = null

        try {
            val useParentForTunnel = !host.hostType.isPhysical &&
                parentHost != null &&
                parentCredentials != null
            val tunnelHost = if (useParentForTunnel) parentHost!! else host
            val tunnelEndpoint = if (useParentForTunnel) {
                EndpointResolver.resolveEndpoint(parentHost!!)
            } else {
                endpoint
            }
            val tunnelCredentials = if (useParentForTunnel) parentCredentials!! else credentials

            val loopback = isLoopbackHost(targetHost)
            val connectResult: TesshResult<Unit>

            if (settings.autoSshTunnelForViewer && loopback) {
                // Loopback target -> open SSH local port forward proactively
                val tunnelResult = sshSessionManager.get().openLocalPortForward(
                    host = tunnelHost,
                    endpoint = tunnelEndpoint,
                    credentials = tunnelCredentials,
                    remoteHost = targetHost,
                    remotePort = targetPort,
                    settings = settings
                )
                if (tunnelResult is TesshResult.Failure) {
                    removeFailedSession(sessionId)
                    return tunnelResult
                }
                val handle = (tunnelResult as TesshResult.Success).data
                tunnelHandle = handle
                updateSessionState(sessionId) { it.copy(isTunneled = true) }

                val client = clientFactory.createForProtocol(protocol)
                displaySession = client
                val config = RemoteDisplayConfig(
                    host = LOCALHOST_IP,
                    port = handle.localPort,
                    protocol = protocol,
                    effectiveUri = effectiveUri,
                    password = viewerPassword,
                    connectionTimeoutSec = settings.connectionTimeoutSec,
                    isTunneled = true,
                    autoSyncClipboard = settings.autoSyncClipboard,
                    useTls = useTls
                )
                connectResult = client.connect(config, callbacks)
            } else {
                // Direct connection attempt first
                val directClient = clientFactory.createForProtocol(protocol)
                displaySession = directClient
                val directConfig = RemoteDisplayConfig(
                    host = targetHost,
                    port = targetPort,
                    protocol = protocol,
                    effectiveUri = effectiveUri,
                    password = viewerPassword,
                    connectionTimeoutSec = settings.connectionTimeoutSec,
                    isTunneled = false,
                    autoSyncClipboard = settings.autoSyncClipboard,
                    useTls = useTls
                )
                val directResult = directClient.connect(directConfig, callbacks)

                if (directResult is TesshResult.Failure &&
                    shouldFallbackToSshTunnel(directResult.error, settings, tunnelCredentials)
                ) {
                    directClient.close()
                    displaySession = null

                    val forwardRemoteHost = if (targetHost.equals(tunnelEndpoint.ip, ignoreCase = true)) {
                        LOCALHOST_IP
                    } else {
                        targetHost
                    }
                    val tunnelResult = sshSessionManager.get().openLocalPortForward(
                        host = tunnelHost,
                        endpoint = tunnelEndpoint,
                        credentials = tunnelCredentials,
                        remoteHost = forwardRemoteHost,
                        remotePort = targetPort,
                        settings = settings
                    )
                    if (tunnelResult is TesshResult.Failure) {
                        removeFailedSession(sessionId)
                        return tunnelResult
                    }
                    val handle = (tunnelResult as TesshResult.Success).data
                    tunnelHandle = handle
                    updateSessionState(sessionId) { it.copy(isTunneled = true) }

                    val tunneledClient = clientFactory.createForProtocol(protocol)
                    displaySession = tunneledClient
                    val tunneledConfig = RemoteDisplayConfig(
                        host = LOCALHOST_IP,
                        port = handle.localPort,
                        protocol = protocol,
                        effectiveUri = effectiveUri,
                        password = viewerPassword,
                        connectionTimeoutSec = settings.connectionTimeoutSec,
                        isTunneled = true,
                        autoSyncClipboard = settings.autoSyncClipboard,
                        useTls = useTls
                    )
                    connectResult = tunneledClient.connect(tunneledConfig, callbacks)
                } else {
                    connectResult = directResult
                }
            }

            if (connectResult is TesshResult.Failure) {
                runCatching { displaySession?.close() }
                runCatching { tunnelHandle?.close() }
                removeFailedSession(sessionId)
                return connectResult
            }

            val finalClient = displaySession!!
            val pointerChannel = Channel<Pair<Int, Int>>(Channel.CONFLATED)
            val pointerJob = managerScope.launch {
                for ((px, py) in pointerChannel) {
                    finalClient.sendPointerEvent(px, py, 0)
                }
            }
            val sessionTelemetryCreds = copyCredentials(credentials)
            sessionMutex.withLock {
                activeSessions[sessionId] = ActiveViewerSession(
                    sessionId = sessionId,
                    hostId = host.id,
                    protocol = protocol,
                    displaySession = finalClient,
                    tunnelHandle = tunnelHandle,
                    frameBufferFlow = fbFlow,
                    pointerChannel = pointerChannel,
                    pointerJob = pointerJob,
                    telemetryCredentials = sessionTelemetryCreds
                )
            }

            setActiveSession(sessionId)
            notifyServiceSessionCount(settings.keepSessionsInBackground)
            return TesshResult.Success(sessionId)
        } finally {
            viewerPassword?.fill('\u0000')
        }
    }

    override suspend fun closeSession(sessionId: String) {
        val removed = sessionMutex.withLock {
            activeSessions.remove(sessionId)
        }
        removed?.let { session ->
            session.pointerChannel.close()
            session.pointerJob.cancel()
            session.telemetryCredentials?.clear()
            runCatching { session.displaySession.close() }
            runCatching { session.tunnelHandle?.close() }
            session.frameBufferFlow.value = null
        }
        frameBufferFlows.remove(sessionId)
        _sessions.update { it - sessionId }

        if (activeSessionId == sessionId) {
            val nextId = activeSessions.keys.firstOrNull()
            setActiveSession(nextId)
        }
        notifyServiceSessionCount(latestSettings.keepSessionsInBackground)
    }

    override suspend fun closeAllSessions() {
        val all = sessionMutex.withLock {
            val copy = activeSessions.values.toList()
            activeSessions.clear()
            copy
        }
        for (session in all) {
            session.pointerChannel.close()
            session.pointerJob.cancel()
            session.telemetryCredentials?.clear()
            runCatching { session.displaySession.close() }
            runCatching { session.tunnelHandle?.close() }
            session.frameBufferFlow.value = null
        }
        frameBufferFlows.clear()
        activeSessionId = null
        _sessions.value = emptyMap()
        notifyServiceSessionCount(latestSettings.keepSessionsInBackground)
    }

    override suspend fun setActiveSession(sessionId: String?) {
        activeSessionId = sessionId
        val snapshot = activeSessions.values.toList()
        for (session in snapshot) {
            val shouldPause = session.sessionId != sessionId
            session.displaySession.setPaused(shouldPause)
        }
        _sessions.update { current ->
            current.mapValues { (id, state) ->
                val shouldPause = id != sessionId
                if (state.isPaused != shouldPause) state.copy(isPaused = shouldPause) else state
            }
        }
    }

    override fun setInputMode(sessionId: String, mode: RemoteInputMode) {
        updateSessionState(sessionId) { it.copy(inputMode = mode) }
    }

    override fun setScaleMode(sessionId: String, mode: ViewerScaleMode) {
        updateSessionState(sessionId) { it.copy(scaleMode = mode) }
    }

    override fun moveCursorRelative(
        sessionId: String,
        dxNormalized: Float,
        dyNormalized: Float,
        sensitivity: Float
    ) {
        val state = _sessions.value[sessionId] ?: return
        val next = inputController.applyTrackpadDelta(
            currentX = state.cursorX,
            currentY = state.cursorY,
            dxNormalized = dxNormalized,
            dyNormalized = dyNormalized,
            sensitivity = sensitivity
        )
        updateCursorAndDispatchPointer(sessionId, next.x, next.y)
    }

    override fun moveCursorAbsolute(
        sessionId: String,
        xNormalized: Float,
        yNormalized: Float
    ) {
        val clampedX = xNormalized.coerceIn(0f, 1f)
        val clampedY = yNormalized.coerceIn(0f, 1f)
        updateCursorAndDispatchPointer(sessionId, clampedX, clampedY)
    }

    override suspend fun sendMouseAction(sessionId: String, action: RemoteMouseAction) {
        val session = activeSessions[sessionId] ?: return
        val state = _sessions.value[sessionId] ?: return
        val (px, py) = inputController.normalizedToFramebuffer(
            normalizedX = state.cursorX,
            normalizedY = state.cursorY,
            framebufferWidth = state.framebufferWidth.coerceAtLeast(1),
            framebufferHeight = state.framebufferHeight.coerceAtLeast(1)
        )
        for (step in inputController.mapMouseAction(action)) {
            session.displaySession.sendPointerEvent(px, py, step.buttonMask)
            if (step.delayAfterMs > 0L) {
                delay(step.delayAfterMs)
            }
        }
    }

    override suspend fun sendMouseActionAt(
        sessionId: String,
        action: RemoteMouseAction,
        xNormalized: Float,
        yNormalized: Float
    ) {
        val clampedX = xNormalized.coerceIn(0f, 1f)
        val clampedY = yNormalized.coerceIn(0f, 1f)
        updateSessionState(sessionId) { it.copy(cursorX = clampedX, cursorY = clampedY) }
        val session = activeSessions[sessionId] ?: return
        val state = _sessions.value[sessionId] ?: return
        val (px, py) = inputController.normalizedToFramebuffer(
            normalizedX = clampedX,
            normalizedY = clampedY,
            framebufferWidth = state.framebufferWidth.coerceAtLeast(1),
            framebufferHeight = state.framebufferHeight.coerceAtLeast(1)
        )
        session.displaySession.sendPointerEvent(px, py, 0)
        for (step in inputController.mapMouseAction(action)) {
            session.displaySession.sendPointerEvent(px, py, step.buttonMask)
            if (step.delayAfterMs > 0L) {
                delay(step.delayAfterMs)
            }
        }
    }

    override suspend fun sendKeyEvent(sessionId: String, keyCode: RemoteKeyCode, pressed: Boolean) {
        val session = activeSessions[sessionId] ?: return
        val translated = inputController.toKeyEvent(keyCode, pressed)
        session.displaySession.sendKeyEvent(
            keyCode = translated.keyCode,
            keySym = translated.x11KeySym,
            xtScancode = translated.xtScancode,
            pressed = translated.pressed
        )
    }

    override suspend fun sendKeyTap(
        sessionId: String,
        keyCode: RemoteKeyCode,
        modifiers: Set<RemoteKeyCode>
    ) {
        val session = activeSessions[sessionId] ?: return
        for (event in inputController.mapKeyTap(keyCode, modifiers)) {
            session.displaySession.sendKeyEvent(
                keyCode = event.keyCode,
                keySym = event.x11KeySym,
                xtScancode = event.xtScancode,
                pressed = event.pressed
            )
        }
    }

    override suspend fun sendText(sessionId: String, text: String) {
        if (text.isEmpty()) return
        val session = activeSessions[sessionId] ?: return
        when (session.protocol) {
            ViewerProtocol.VNC -> {
                for ((keySym, pressed) in inputController.mapTextToX11Events(text)) {
                    session.displaySession.sendKeySym(keySym, pressed)
                }
            }
            ViewerProtocol.SPICE -> {
                for ((scancode, pressed) in inputController.mapTextToXtEvents(text)) {
                    session.displaySession.sendXtScancode(scancode, pressed)
                }
            }
        }
    }

    override suspend fun sendKeyCombo(sessionId: String, combo: RemoteKeyCombo) {
        val session = activeSessions[sessionId] ?: return
        for (event in inputController.mapKeyCombo(combo)) {
            session.displaySession.sendKeyEvent(
                keyCode = event.keyCode,
                keySym = event.x11KeySym,
                xtScancode = event.xtScancode,
                pressed = event.pressed
            )
        }
    }

    override suspend fun syncClipboardToRemote(sessionId: String, text: String) {
        val session = activeSessions[sessionId] ?: return
        session.displaySession.sendClientClipboard(text)
    }

    override fun observeRemoteClipboard(): Flow<Pair<String, String>> = _remoteClipboard.asSharedFlow()

    override fun markNetworkInterrupted() {
        _sessions.update { current ->
            current.mapValues { (_, state) ->
                if (state.status == ViewerSessionStatus.CONNECTED ||
                    state.status == ViewerSessionStatus.CONNECTING
                ) {
                    state.copy(
                        status = ViewerSessionStatus.RECONNECTING,
                        error = TesshError.ViewerDisconnected
                    )
                } else {
                    state
                }
            }
        }
    }

    private fun updateCursorAndDispatchPointer(
        sessionId: String,
        normalizedX: Float,
        normalizedY: Float
    ) {
        updateSessionState(sessionId) { it.copy(cursorX = normalizedX, cursorY = normalizedY) }
        val session = activeSessions[sessionId] ?: return
        val state = _sessions.value[sessionId] ?: return
        val (px, py) = inputController.normalizedToFramebuffer(
            normalizedX = normalizedX,
            normalizedY = normalizedY,
            framebufferWidth = state.framebufferWidth.coerceAtLeast(1),
            framebufferHeight = state.framebufferHeight.coerceAtLeast(1)
        )
        session.pointerChannel.trySend(px to py)
    }

    private fun copyCredentials(credentials: AuthCredentials): AuthCredentials? = when (credentials) {
        is AuthCredentials.Password -> AuthCredentials.Password(credentials.password.copyOf())
        is AuthCredentials.SshKey -> AuthCredentials.SshKey(
            keyId = credentials.keyId,
            privateKeyBytes = credentials.privateKeyBytes.copyOf(),
            passphrase = credentials.passphrase?.copyOf()
        )
        AuthCredentials.None -> null
    }

    private fun createCallbacks(
        sessionId: String,
        fbFlow: MutableStateFlow<ViewerFrameBuffer?>
    ): RemoteDisplayCallbacks = object : RemoteDisplayCallbacks {
        override fun onConnected(width: Int, height: Int, desktopName: String) {
            updateSessionState(sessionId) {
                it.copy(
                    status = ViewerSessionStatus.CONNECTED,
                    framebufferWidth = width,
                    framebufferHeight = height,
                    error = null
                )
            }
        }

        override fun onFramebufferUpdate(frameBuffer: ViewerFrameBuffer) {
            fbFlow.value = frameBuffer
            val existing = _sessions.value[sessionId]
            if (existing != null &&
                (existing.framebufferWidth != frameBuffer.width || existing.framebufferHeight != frameBuffer.height)
            ) {
                updateSessionState(sessionId) {
                    it.copy(
                        framebufferWidth = frameBuffer.width,
                        framebufferHeight = frameBuffer.height
                    )
                }
            }
        }

        override fun onDesktopSizeChanged(width: Int, height: Int) {
            updateSessionState(sessionId) {
                it.copy(
                    framebufferWidth = width,
                    framebufferHeight = height
                )
            }
        }

        override fun onRemoteClipboard(text: String) {
            if (latestSettings.autoSyncClipboard) {
                _remoteClipboard.tryEmit(sessionId to text)
            }
        }

        override fun onDisconnected(error: TesshError?) {
            updateSessionState(sessionId) {
                it.copy(
                    status = ViewerSessionStatus.DISCONNECTED,
                    error = error ?: TesshError.ViewerDisconnected
                )
            }
            activeSessions[sessionId]?.let { session ->
                runCatching { session.tunnelHandle?.close() }
            }
        }

        override fun onError(error: TesshError) {
            updateSessionState(sessionId) {
                it.copy(
                    status = ViewerSessionStatus.ERROR,
                    error = error
                )
            }
        }
    }

    private fun updateSessionState(
        sessionId: String,
        transform: (ViewerSessionState) -> ViewerSessionState
    ) {
        _sessions.update { current ->
            val existing = current[sessionId] ?: return@update current
            current + (sessionId to transform(existing))
        }
    }

    private fun removeFailedSession(sessionId: String) {
        frameBufferFlows.remove(sessionId)
        _sessions.update { it - sessionId }
    }

    private fun notifyServiceSessionCount(keepInBackground: Boolean) {
        val sshCount = runCatching { sshSessionManager.get().sessions.value.size }.getOrDefault(0)
        val viewerCount = activeSessions.size
        sessionServiceController.onActiveSessionsChanged(
            sshCount = sshCount,
            viewerCount = viewerCount,
            keepInBackground = keepInBackground
        )
    }

    private fun shouldFallbackToSshTunnel(
        error: TesshError,
        settings: AppSettings,
        tunnelCredentials: AuthCredentials
    ): Boolean {
        if (!settings.autoSshTunnelForViewer) return false
        if (tunnelCredentials is AuthCredentials.None) return false
        return error == TesshError.HostUnreachable ||
            error == TesshError.ConnectionTimeout ||
            error == TesshError.ViewerDisconnected
    }

    companion object {
        private const val LOCALHOST_IP = "127.0.0.1"

        fun isLoopbackHost(host: String): Boolean {
            val normalized = host.trim().lowercase()
            return normalized == "localhost" ||
                normalized == "127.0.0.1" ||
                normalized == "::1" ||
                normalized == "0:0:0:0:0:0:0:1" ||
                normalized.startsWith("127.")
        }
    }
}
