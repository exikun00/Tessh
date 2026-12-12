package com.exikun00.tessh.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

object SettingsPreferenceKeys {
    // Red y Conexiones (5)
    val CONNECTION_TIMEOUT_SEC = intPreferencesKey("connection_timeout_sec")
    val SSH_KEEP_ALIVE_INTERVAL_SEC = intPreferencesKey("ssh_keep_alive_interval_sec")
    val STRICT_HOST_KEY_VERIFICATION = booleanPreferencesKey("strict_host_key_verification")
    val AUTO_SSH_TUNNEL_FOR_VIEWER = booleanPreferencesKey("auto_ssh_tunnel_for_viewer")
    val WOL_PORT = intPreferencesKey("wol_port")

    // Telemetría y Encendido (3)
    val AUTO_STATUS_POLLING_ENABLED = booleanPreferencesKey("auto_status_polling_enabled")
    val TELEMETRY_INTERVAL_SEC = intPreferencesKey("telemetry_interval_sec")
    val POWER_ON_WAIT_TIMEOUT_SEC = intPreferencesKey("power_on_wait_timeout_sec")

    // Terminal SSH (4)
    val TERMINAL_FONT_SIZE_SP = intPreferencesKey("terminal_font_size_sp")
    val TERMINAL_SCROLLBACK_LINES = intPreferencesKey("terminal_scrollback_lines")
    val KEEP_SCREEN_ON_DURING_SESSION = booleanPreferencesKey("keep_screen_on_during_session")
    val EXTRA_KEYS_HAPTIC_FEEDBACK = booleanPreferencesKey("extra_keys_haptic_feedback")

    // Remote Viewer (4)
    val DEFAULT_INPUT_MODE = stringPreferencesKey("default_input_mode")
    val TRACKPAD_SENSITIVITY = floatPreferencesKey("trackpad_sensitivity")
    val DEFAULT_SCALING_MODE = stringPreferencesKey("default_scaling_mode")
    val AUTO_SYNC_CLIPBOARD = booleanPreferencesKey("auto_sync_clipboard")

    // Seguridad y Servicio (2)
    val KEEP_SESSIONS_IN_BACKGROUND = booleanPreferencesKey("keep_sessions_in_background")
    val REQUIRE_BIOMETRIC_FOR_CREDENTIALS = booleanPreferencesKey("require_biometric_for_credentials")

    val ALL_KEYS: Set<Preferences.Key<*>> = setOf(
        CONNECTION_TIMEOUT_SEC,
        SSH_KEEP_ALIVE_INTERVAL_SEC,
        STRICT_HOST_KEY_VERIFICATION,
        AUTO_SSH_TUNNEL_FOR_VIEWER,
        WOL_PORT,
        AUTO_STATUS_POLLING_ENABLED,
        TELEMETRY_INTERVAL_SEC,
        POWER_ON_WAIT_TIMEOUT_SEC,
        TERMINAL_FONT_SIZE_SP,
        TERMINAL_SCROLLBACK_LINES,
        KEEP_SCREEN_ON_DURING_SESSION,
        EXTRA_KEYS_HAPTIC_FEEDBACK,
        DEFAULT_INPUT_MODE,
        TRACKPAD_SENSITIVITY,
        DEFAULT_SCALING_MODE,
        AUTO_SYNC_CLIPBOARD,
        KEEP_SESSIONS_IN_BACKGROUND,
        REQUIRE_BIOMETRIC_FOR_CREDENTIALS
    )
}

fun Preferences.toAppSettings(): AppSettings {
    val defaults = AppSettings()
    return AppSettings(
        connectionTimeoutSec = this[SettingsPreferenceKeys.CONNECTION_TIMEOUT_SEC]
            ?: defaults.connectionTimeoutSec,
        sshKeepAliveIntervalSec = this[SettingsPreferenceKeys.SSH_KEEP_ALIVE_INTERVAL_SEC]
            ?: defaults.sshKeepAliveIntervalSec,
        strictHostKeyVerification = this[SettingsPreferenceKeys.STRICT_HOST_KEY_VERIFICATION]
            ?: defaults.strictHostKeyVerification,
        autoSshTunnelForViewer = this[SettingsPreferenceKeys.AUTO_SSH_TUNNEL_FOR_VIEWER]
            ?: defaults.autoSshTunnelForViewer,
        wolPort = this[SettingsPreferenceKeys.WOL_PORT]
            ?: defaults.wolPort,
        autoStatusPollingEnabled = this[SettingsPreferenceKeys.AUTO_STATUS_POLLING_ENABLED]
            ?: defaults.autoStatusPollingEnabled,
        telemetryIntervalSec = this[SettingsPreferenceKeys.TELEMETRY_INTERVAL_SEC]
            ?: defaults.telemetryIntervalSec,
        powerOnWaitTimeoutSec = this[SettingsPreferenceKeys.POWER_ON_WAIT_TIMEOUT_SEC]
            ?: defaults.powerOnWaitTimeoutSec,
        terminalFontSizeSp = this[SettingsPreferenceKeys.TERMINAL_FONT_SIZE_SP]
            ?: defaults.terminalFontSizeSp,
        terminalScrollbackLines = this[SettingsPreferenceKeys.TERMINAL_SCROLLBACK_LINES]
            ?: defaults.terminalScrollbackLines,
        keepScreenOnDuringSession = this[SettingsPreferenceKeys.KEEP_SCREEN_ON_DURING_SESSION]
            ?: defaults.keepScreenOnDuringSession,
        extraKeysHapticFeedback = this[SettingsPreferenceKeys.EXTRA_KEYS_HAPTIC_FEEDBACK]
            ?: defaults.extraKeysHapticFeedback,
        defaultInputMode = this[SettingsPreferenceKeys.DEFAULT_INPUT_MODE]
            ?.let { raw -> RemoteInputMode.entries.firstOrNull { it.name == raw } }
            ?: defaults.defaultInputMode,
        trackpadSensitivity = this[SettingsPreferenceKeys.TRACKPAD_SENSITIVITY]
            ?: defaults.trackpadSensitivity,
        defaultScalingMode = this[SettingsPreferenceKeys.DEFAULT_SCALING_MODE]
            ?.let { raw -> ViewerScaleMode.entries.firstOrNull { it.name == raw } }
            ?: defaults.defaultScalingMode,
        autoSyncClipboard = this[SettingsPreferenceKeys.AUTO_SYNC_CLIPBOARD]
            ?: defaults.autoSyncClipboard,
        keepSessionsInBackground = this[SettingsPreferenceKeys.KEEP_SESSIONS_IN_BACKGROUND]
            ?: defaults.keepSessionsInBackground,
        requireBiometricForCredentials = this[SettingsPreferenceKeys.REQUIRE_BIOMETRIC_FOR_CREDENTIALS]
            ?: defaults.requireBiometricForCredentials
    )
}

fun MutablePreferences.writeAppSettings(settings: AppSettings) {
    this[SettingsPreferenceKeys.CONNECTION_TIMEOUT_SEC] = settings.connectionTimeoutSec
    this[SettingsPreferenceKeys.SSH_KEEP_ALIVE_INTERVAL_SEC] = settings.sshKeepAliveIntervalSec
    this[SettingsPreferenceKeys.STRICT_HOST_KEY_VERIFICATION] = settings.strictHostKeyVerification
    this[SettingsPreferenceKeys.AUTO_SSH_TUNNEL_FOR_VIEWER] = settings.autoSshTunnelForViewer
    this[SettingsPreferenceKeys.WOL_PORT] = settings.wolPort
    this[SettingsPreferenceKeys.AUTO_STATUS_POLLING_ENABLED] = settings.autoStatusPollingEnabled
    this[SettingsPreferenceKeys.TELEMETRY_INTERVAL_SEC] = settings.telemetryIntervalSec
    this[SettingsPreferenceKeys.POWER_ON_WAIT_TIMEOUT_SEC] = settings.powerOnWaitTimeoutSec
    this[SettingsPreferenceKeys.TERMINAL_FONT_SIZE_SP] = settings.terminalFontSizeSp
    this[SettingsPreferenceKeys.TERMINAL_SCROLLBACK_LINES] = settings.terminalScrollbackLines
    this[SettingsPreferenceKeys.KEEP_SCREEN_ON_DURING_SESSION] = settings.keepScreenOnDuringSession
    this[SettingsPreferenceKeys.EXTRA_KEYS_HAPTIC_FEEDBACK] = settings.extraKeysHapticFeedback
    this[SettingsPreferenceKeys.DEFAULT_INPUT_MODE] = settings.defaultInputMode.name
    this[SettingsPreferenceKeys.TRACKPAD_SENSITIVITY] = settings.trackpadSensitivity
    this[SettingsPreferenceKeys.DEFAULT_SCALING_MODE] = settings.defaultScalingMode.name
    this[SettingsPreferenceKeys.AUTO_SYNC_CLIPBOARD] = settings.autoSyncClipboard
    this[SettingsPreferenceKeys.KEEP_SESSIONS_IN_BACKGROUND] = settings.keepSessionsInBackground
    this[SettingsPreferenceKeys.REQUIRE_BIOMETRIC_FOR_CREDENTIALS] = settings.requireBiometricForCredentials
}

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val dataStore: DataStore<Preferences>
) : SettingsRepository {

    override fun observeSettings(): Flow<AppSettings> =
        dataStore.data
            .catch { exception ->
                if (exception is IOException) {
                    emit(emptyPreferences())
                } else {
                    throw exception
                }
            }
            .map { prefs -> prefs.toAppSettings() }

    override suspend fun getSettings(): AppSettings = observeSettings().first()

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val current = prefs.toAppSettings()
            val updated = transform(current)
            prefs.writeAppSettings(updated)
        }
    }

    override suspend fun resetToDefaults() {
        dataStore.edit { prefs ->
            prefs.clear()
        }
    }

    // Individual preference update methods for all 18 AppSettings fields
    suspend fun setConnectionTimeoutSec(seconds: Int) =
        updateSettings { it.copy(connectionTimeoutSec = seconds) }

    suspend fun setSshKeepAliveIntervalSec(seconds: Int) =
        updateSettings { it.copy(sshKeepAliveIntervalSec = seconds) }

    suspend fun setStrictHostKeyVerification(enabled: Boolean) =
        updateSettings { it.copy(strictHostKeyVerification = enabled) }

    suspend fun setAutoSshTunnelForViewer(enabled: Boolean) =
        updateSettings { it.copy(autoSshTunnelForViewer = enabled) }

    suspend fun setWolPort(port: Int) =
        updateSettings { it.copy(wolPort = port) }

    suspend fun setAutoStatusPollingEnabled(enabled: Boolean) =
        updateSettings { it.copy(autoStatusPollingEnabled = enabled) }

    suspend fun setTelemetryIntervalSec(seconds: Int) =
        updateSettings { it.copy(telemetryIntervalSec = seconds) }

    suspend fun setPowerOnWaitTimeoutSec(seconds: Int) =
        updateSettings { it.copy(powerOnWaitTimeoutSec = seconds) }

    suspend fun setTerminalFontSizeSp(sizeSp: Int) =
        updateSettings { it.copy(terminalFontSizeSp = sizeSp) }

    suspend fun setTerminalScrollbackLines(lines: Int) =
        updateSettings { it.copy(terminalScrollbackLines = lines) }

    suspend fun setKeepScreenOnDuringSession(enabled: Boolean) =
        updateSettings { it.copy(keepScreenOnDuringSession = enabled) }

    suspend fun setExtraKeysHapticFeedback(enabled: Boolean) =
        updateSettings { it.copy(extraKeysHapticFeedback = enabled) }

    suspend fun setDefaultInputMode(mode: RemoteInputMode) =
        updateSettings { it.copy(defaultInputMode = mode) }

    suspend fun setTrackpadSensitivity(sensitivity: Float) =
        updateSettings { it.copy(trackpadSensitivity = sensitivity) }

    suspend fun setDefaultScalingMode(mode: ViewerScaleMode) =
        updateSettings { it.copy(defaultScalingMode = mode) }

    suspend fun setAutoSyncClipboard(enabled: Boolean) =
        updateSettings { it.copy(autoSyncClipboard = enabled) }

    suspend fun setKeepSessionsInBackground(enabled: Boolean) =
        updateSettings { it.copy(keepSessionsInBackground = enabled) }

    suspend fun setRequireBiometricForCredentials(enabled: Boolean) =
        updateSettings { it.copy(requireBiometricForCredentials = enabled) }
}
