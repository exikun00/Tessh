package com.exikun00.tessh.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.exikun00.tessh.data.repository.SettingsPreferenceKeys
import com.exikun00.tessh.data.repository.SettingsRepositoryImpl
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.ViewerScaleMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsRepositoryImplTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createRepository(scope: TestScope): Pair<SettingsRepositoryImpl, androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>> {
        val file = File(tempFolder.newFolder(), "test_settings.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope.backgroundScope,
            produceFile = { file }
        )
        return SettingsRepositoryImpl(dataStore) to dataStore
    }

    @Test
    fun `all 18 preference keys are uniquely defined`() {
        assertEquals(18, SettingsPreferenceKeys.ALL_KEYS.size)
        assertEquals(18, SettingsPreferenceKeys.ALL_KEYS.map { it.name }.toSet().size)
    }

    @Test
    fun `initial settings match AppSettings defaults`() = runTest(UnconfinedTestDispatcher()) {
        val (repo, _) = createRepository(this)
        assertEquals(AppSettings(), repo.getSettings())
        assertEquals(AppSettings(), repo.observeSettings().first())
    }

    @Test
    fun `updating all 18 settings individually persists and resetToDefaults restores defaults`() =
        runTest(UnconfinedTestDispatcher()) {
            val (repo, _) = createRepository(this)

            repo.setConnectionTimeoutSec(25)
            repo.setSshKeepAliveIntervalSec(45)
            repo.setStrictHostKeyVerification(false)
            repo.setAutoSshTunnelForViewer(false)
            repo.setWolPort(7)
            repo.setAutoStatusPollingEnabled(false)
            repo.setTelemetryIntervalSec(12)
            repo.setPowerOnWaitTimeoutSec(90)
            repo.setTerminalFontSizeSp(16)
            repo.setTerminalScrollbackLines(5000)
            repo.setKeepScreenOnDuringSession(false)
            repo.setExtraKeysHapticFeedback(false)
            repo.setDefaultInputMode(RemoteInputMode.DIRECT)
            repo.setTrackpadSensitivity(2.0f)
            repo.setDefaultScalingMode(ViewerScaleMode.NATIVE_1_TO_1)
            repo.setAutoSyncClipboard(false)
            repo.setKeepSessionsInBackground(false)
            repo.setRequireBiometricForCredentials(true)

            val expected = AppSettings(
                connectionTimeoutSec = 25,
                sshKeepAliveIntervalSec = 45,
                strictHostKeyVerification = false,
                autoSshTunnelForViewer = false,
                wolPort = 7,
                autoStatusPollingEnabled = false,
                telemetryIntervalSec = 12,
                powerOnWaitTimeoutSec = 90,
                terminalFontSizeSp = 16,
                terminalScrollbackLines = 5000,
                keepScreenOnDuringSession = false,
                extraKeysHapticFeedback = false,
                defaultInputMode = RemoteInputMode.DIRECT,
                trackpadSensitivity = 2.0f,
                defaultScalingMode = ViewerScaleMode.NATIVE_1_TO_1,
                autoSyncClipboard = false,
                keepSessionsInBackground = false,
                requireBiometricForCredentials = true
            )

            assertEquals(expected, repo.getSettings())
            assertEquals(expected, repo.observeSettings().first())

            repo.resetToDefaults()
            assertEquals(AppSettings(), repo.getSettings())
        }

    @Test
    fun `invalid stored enum strings gracefully fall back to defaults`() =
        runTest(UnconfinedTestDispatcher()) {
            val (repo, dataStore) = createRepository(this)
            dataStore.edit { prefs ->
                prefs[SettingsPreferenceKeys.DEFAULT_INPUT_MODE] = "LEGACY_MODE"
                prefs[SettingsPreferenceKeys.DEFAULT_SCALING_MODE] = "UNKNOWN_SCALE"
            }

            val settings = repo.getSettings()
            assertEquals(RemoteInputMode.TRACKPAD, settings.defaultInputMode)
            assertEquals(ViewerScaleMode.FIT, settings.defaultScalingMode)
        }
}
