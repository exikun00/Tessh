package com.exikun00.tessh.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.exikun00.tessh.domain.engine.SessionServiceController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SessionServiceControllerImpl @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val sessionRegistry: SessionRegistry
) : SessionServiceController {

    override val isServiceRunning: StateFlow<Boolean> = sessionRegistry.isServiceRunning

    override fun onActiveSessionsChanged(
        sshCount: Int,
        viewerCount: Int,
        keepInBackground: Boolean
    ) {
        sessionRegistry.updateCounts(sshCount = sshCount, viewerCount = viewerCount)
        val total = sessionRegistry.totalActiveSessions

        if (total > 0 && keepInBackground) {
            val intent = Intent(context, TesshConnectionService::class.java).apply {
                action = TesshConnectionService.ACTION_START_OR_UPDATE
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        } else if (sessionRegistry.isServiceRunning.value) {
            stopService()
        }
    }

    override fun stopService() {
        val intent = Intent(context, TesshConnectionService::class.java).apply {
            action = TesshConnectionService.ACTION_STOP
        }
        runCatching {
            context.stopService(intent)
        }
        sessionRegistry.setServiceRunning(false)
    }
}
