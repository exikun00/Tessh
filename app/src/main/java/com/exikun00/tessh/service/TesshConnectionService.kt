package com.exikun00.tessh.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.exikun00.tessh.MainActivity
import com.exikun00.tessh.R
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.ViewerSessionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Provider

/**
 * Foreground service keeping SSH & Remote Viewer sessions alive in the background,
 * displaying active session counts with a "Desconectar todo" action, and monitoring
 * network changes via [ConnectivityManager.NetworkCallback].
 */
@AndroidEntryPoint
class TesshConnectionService : Service() {

    @Inject
    lateinit var sessionRegistry: SessionRegistry

    @Inject
    lateinit var sshSessionManagerProvider: Provider<SshSessionManager>

    @Inject
    lateinit var viewerSessionManagerProvider: Provider<ViewerSessionManager>

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastActiveNetworkHandle: Long? = null
    private var isForegroundStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        sessionRegistry.setServiceRunning(true)
        registerNetworkMonitor()
        observeSessionCounts()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT_ALL -> {
                serviceScope.launch {
                    runCatching { sshSessionManagerProvider.get().closeAllSessions() }
                    runCatching { viewerSessionManagerProvider.get().closeAllSessions() }
                    sessionRegistry.invokeDisconnectAll()
                    stopSelfSafely()
                }
                return START_NOT_STICKY
            }

            ACTION_STOP -> {
                stopSelfSafely()
                return START_NOT_STICKY
            }
        }

        val sshCount = sessionRegistry.sshSessionCount.value
        val viewerCount = sessionRegistry.viewerSessionCount.value
        if (sshCount + viewerCount <= 0) {
            // Android requires startForeground within 5s after startForegroundService,
            // so promote briefly before stopping cleanly.
            promoteToForeground(buildNotification(0, 0))
            stopSelfSafely()
            return START_NOT_STICKY
        }

        promoteToForeground(buildNotification(sshCount, viewerCount))
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        unregisterNetworkMonitor()
        sessionRegistry.setServiceRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeSessionCounts() {
        serviceScope.launch {
            combine(
                sessionRegistry.sshSessionCount,
                sessionRegistry.viewerSessionCount
            ) { sshCount, viewerCount -> sshCount to viewerCount }
                .collect { (sshCount, viewerCount) ->
                    if (sshCount + viewerCount <= 0) {
                        if (isForegroundStarted) {
                            stopSelfSafely()
                        }
                    } else if (isForegroundStarted) {
                        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        manager.notify(NOTIFICATION_ID, buildNotification(sshCount, viewerCount))
                    }
                }
        }
    }

    private fun promoteToForeground(notification: Notification) {
        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundType)
        isForegroundStarted = true
    }

    private fun stopSelfSafely() {
        if (isForegroundStarted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForegroundStarted = false
        }
        sessionRegistry.setServiceRunning(false)
        stopSelf()
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        lastActiveNetworkHandle = cm.activeNetwork?.networkHandle

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val handle = network.networkHandle
                val previous = lastActiveNetworkHandle
                lastActiveNetworkHandle = handle
                if (previous != null && previous != handle) {
                    notifyNetworkInterrupted()
                }
            }

            override fun onLost(network: Network) {
                if (lastActiveNetworkHandle == network.networkHandle) {
                    lastActiveNetworkHandle = null
                    notifyNetworkInterrupted()
                }
            }
        }

        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }
    }

    private fun unregisterNetworkMonitor() {
        val cm = connectivityManager ?: return
        val cb = networkCallback ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun notifyNetworkInterrupted() {
        runCatching { sshSessionManagerProvider.get().markNetworkInterrupted() }
        runCatching { viewerSessionManagerProvider.get().markNetworkInterrupted() }
        sessionRegistry.invokeNetworkInterrupted()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Sesiones activas de TESSH",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantiene activas tus sesiones SSH y Remote Viewer en segundo plano"
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(sshCount: Int, viewerCount: Int): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disconnectIntent = Intent(this, TesshConnectionService::class.java).apply {
            action = ACTION_DISCONNECT_ALL
        }
        val disconnectPendingIntent = PendingIntent.getService(
            this,
            1,
            disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val summary = buildSessionSummary(sshCount, viewerCount)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tessh)
            .setContentTitle("TESSH — Sesiones activas")
            .setContentText(summary)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openAppPendingIntent)
            .addAction(
                0,
                "Desconectar todo",
                disconnectPendingIntent
            )
            .build()
    }

    private fun buildSessionSummary(sshCount: Int, viewerCount: Int): String = when {
        sshCount > 0 && viewerCount > 0 -> "$sshCount SSH · $viewerCount Remote Viewer"
        sshCount == 1 -> "1 sesión SSH activa"
        sshCount > 1 -> "$sshCount sesiones SSH activas"
        viewerCount == 1 -> "1 sesión Remote Viewer activa"
        viewerCount > 1 -> "$viewerCount sesiones Remote Viewer activas"
        else -> "Cerrando sesiones..."
    }

    companion object {
        const val CHANNEL_ID = "tessh_active_sessions"
        const val NOTIFICATION_ID = 4101
        const val ACTION_START_OR_UPDATE = "com.exikun00.tessh.service.ACTION_START_OR_UPDATE"
        const val ACTION_DISCONNECT_ALL = "com.exikun00.tessh.service.ACTION_DISCONNECT_ALL"
        const val ACTION_STOP = "com.exikun00.tessh.service.ACTION_STOP"
    }
}
