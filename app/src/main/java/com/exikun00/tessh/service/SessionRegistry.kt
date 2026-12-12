package com.exikun00.tessh.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Application-wide singleton registry tracking active SSH & Remote Viewer sessions
 * independently of any ViewModel lifecycle.
 */
@Singleton
class SessionRegistry @Inject constructor() {

    private val _sshSessionCount = MutableStateFlow(0)
    val sshSessionCount: StateFlow<Int> = _sshSessionCount.asStateFlow()

    private val _viewerSessionCount = MutableStateFlow(0)
    val viewerSessionCount: StateFlow<Int> = _viewerSessionCount.asStateFlow()

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    @Volatile
    var hasAuthoritativeSshCounter: Boolean = false
        private set

    private val disconnectAllCallbacks = ConcurrentHashMap<String, suspend () -> Unit>()
    private val networkInterruptedCallbacks = ConcurrentHashMap<String, () -> Unit>()

    val totalActiveSessions: Int
        get() = _sshSessionCount.value + _viewerSessionCount.value

    fun updateSshSessionCount(count: Int) {
        hasAuthoritativeSshCounter = true
        _sshSessionCount.value = count.coerceAtLeast(0)
    }

    fun updateViewerSessionCount(count: Int) {
        _viewerSessionCount.value = count.coerceAtLeast(0)
    }

    fun updateCounts(sshCount: Int, viewerCount: Int) {
        if (!hasAuthoritativeSshCounter) {
            _sshSessionCount.value = sshCount.coerceAtLeast(0)
        }
        _viewerSessionCount.value = viewerCount.coerceAtLeast(0)
    }

    fun setServiceRunning(running: Boolean) {
        _isServiceRunning.value = running
    }

    fun registerDisconnectAllCallback(key: String, callback: suspend () -> Unit) {
        disconnectAllCallbacks[key] = callback
    }

    fun registerNetworkInterruptedCallback(key: String, callback: () -> Unit) {
        networkInterruptedCallbacks[key] = callback
    }

    suspend fun invokeDisconnectAll() {
        for (callback in disconnectAllCallbacks.values) {
            runCatching { callback() }
        }
    }

    fun invokeNetworkInterrupted() {
        for (callback in networkInterruptedCallbacks.values) {
            runCatching { callback() }
        }
    }
}
