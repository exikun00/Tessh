package com.exikun00.tessh.domain.model

enum class RemoteInputMode {
    TRACKPAD,
    DIRECT
}

enum class ViewerScaleMode {
    FIT,
    NATIVE_1_TO_1
}

data class AppSettings(
    // Red y Conexiones
    val connectionTimeoutSec: Int = 10,
    val sshKeepAliveIntervalSec: Int = 30,
    val strictHostKeyVerification: Boolean = true,
    val autoSshTunnelForViewer: Boolean = true,
    val wolPort: Int = 9,
    // Telemetría y Encendido
    val autoStatusPollingEnabled: Boolean = true,
    val telemetryIntervalSec: Int = 5,
    val powerOnWaitTimeoutSec: Int = 60,
    // Terminal SSH
    val terminalFontSizeSp: Int = 13,
    val terminalScrollbackLines: Int = 2000,
    val keepScreenOnDuringSession: Boolean = true,
    val extraKeysHapticFeedback: Boolean = true,
    // Remote Viewer
    val defaultInputMode: RemoteInputMode = RemoteInputMode.TRACKPAD,
    val trackpadSensitivity: Float = 1.25f,
    val defaultScalingMode: ViewerScaleMode = ViewerScaleMode.FIT,
    val autoSyncClipboard: Boolean = true,
    // Seguridad y Servicio
    val keepSessionsInBackground: Boolean = true,
    val requireBiometricForCredentials: Boolean = false
) {
    companion object {
        const val MIN_TERMINAL_FONT_SIZE_SP = 8
        const val MAX_TERMINAL_FONT_SIZE_SP = 24
    }
}
