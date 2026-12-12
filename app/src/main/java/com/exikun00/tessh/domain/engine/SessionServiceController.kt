package com.exikun00.tessh.domain.engine

import kotlinx.coroutines.flow.StateFlow

interface SessionServiceController {
    val isServiceRunning: StateFlow<Boolean>

    fun onActiveSessionsChanged(
        sshCount: Int,
        viewerCount: Int,
        keepInBackground: Boolean
    )

    fun stopService()
}
