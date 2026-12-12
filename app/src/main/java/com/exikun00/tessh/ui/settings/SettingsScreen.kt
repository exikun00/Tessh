package com.exikun00.tessh.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.PackageInfoCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exikun00.tessh.R
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.presentation.SettingsViewModel
import com.exikun00.tessh.presentation.SyncViewModel
import com.exikun00.tessh.domain.sync.SyncPeerSummary
import com.exikun00.tessh.ui.components.BiometricHelper
import com.exikun00.tessh.ui.components.BiometricResult
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshCard
import com.exikun00.tessh.ui.components.TesshConfirmDialog
import com.exikun00.tessh.ui.components.TesshIconSquareButton
import com.exikun00.tessh.ui.components.TesshLogo
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.components.TesshTextField
import com.exikun00.tessh.ui.components.findFragmentActivity
import com.exikun00.tessh.ui.sync.SyncModalScreen
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandDim
import com.exikun00.tessh.ui.theme.BrandElevated
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.BrandSurface
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily
import com.exikun00.tessh.ui.theme.TesshMonoStyles
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val KeepAliveOptions = listOf(0, 15, 30, 60, 120)
private val TelemetryIntervalOptions = listOf(3, 5, 10, 30)
private val PowerOnWaitOptions = listOf(30, 60, 90, 120)
private val ScrollbackOptions = listOf(500, 1000, 2000, 5000)

@Composable
fun SettingsScreen(
    widthSizeClass: WindowWidthSizeClass,
    onBack: () -> Unit,
    showBackButton: Boolean,
    viewModel: SettingsViewModel = hiltViewModel(),
    syncViewModel: SyncViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val syncUiState by syncViewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact
    val context = LocalContext.current
    var isBiometricAuthInFlight by remember { mutableStateOf(false) }

    fun requestBiometricConfirmation(
        title: String,
        subtitle: String,
        onConfirmed: () -> Unit
    ) {
        if (isBiometricAuthInFlight) return
        val activity = context.findFragmentActivity()
        if (activity == null) {
            viewModel.notifyMessage("No se pudo iniciar la verificación de identidad")
            return
        }
        isBiometricAuthInFlight = true
        BiometricHelper.authenticate(
            activity = activity,
            title = title,
            subtitle = subtitle,
            allowDeviceCredential = true
        ) { result ->
            isBiometricAuthInFlight = false
            when (result) {
                BiometricResult.Success -> onConfirmed()
                BiometricResult.Cancelled -> Unit
                is BiometricResult.Error -> viewModel.notifyMessage(result.message)
            }
        }
    }

    fun onToggleBiometricLock(targetEnabled: Boolean) {
        if (targetEnabled == settings.requireBiometricForCredentials) return
        val title = if (targetEnabled) {
            "Activar bloqueo biométrico"
        } else {
            "Desactivar bloqueo biométrico"
        }
        val subtitle = if (targetEnabled) {
            "Confirma con tu huella o clave del dispositivo para activar la protección"
        } else {
            "Confirma con tu huella o clave del dispositivo para desactivar la protección"
        }
        requestBiometricConfirmation(
            title = title,
            subtitle = subtitle
        ) {
            viewModel.setRequireBiometricForCredentials(targetEnabled)
            viewModel.notifyMessage(
                if (targetEnabled) "Bloqueo biométrico activado" else "Bloqueo biométrico desactivado"
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandBg)
    ) {
        SettingsTopBar(
            isCompact = isCompact,
            showBackButton = showBackButton,
            onBack = onBack
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val useTwoColumns = !isCompact && maxWidth >= 660.dp
            val horizontalPadding = if (isCompact) 16.dp else 24.dp
            val verticalPadding = if (isCompact) 16.dp else 20.dp

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                if (useTwoColumns) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 1120.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                NetworkConnectionsCard(
                                    settings = settings,
                                    knownHostsCount = uiState.knownHosts.size,
                                    onConnectionTimeoutChange = viewModel::setConnectionTimeoutSec,
                                    onKeepAliveChange = viewModel::setSshKeepAliveIntervalSec,
                                    onStrictHostKeyChange = viewModel::setStrictHostKeyVerification,
                                    onOpenKnownHosts = viewModel::openKnownHostsDialog,
                                    onAutoTunnelChange = viewModel::setAutoSshTunnelForViewer,
                                    onWolPortChange = viewModel::setWolPort
                                )
                                TelemetryPowerCard(
                                    settings = settings,
                                    onAutoPollingChange = viewModel::setAutoStatusPollingEnabled,
                                    onTelemetryIntervalChange = viewModel::setTelemetryIntervalSec,
                                    onPowerOnTimeoutChange = viewModel::setPowerOnWaitTimeoutSec
                                )
                                AboutAppCard()
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                TerminalSettingsCard(
                                    settings = settings,
                                    onFontSizeChange = viewModel::setTerminalFontSizeSp,
                                    onScrollbackChange = viewModel::setTerminalScrollbackLines,
                                    onKeepScreenOnChange = viewModel::setKeepScreenOnDuringSession,
                                    onHapticFeedbackChange = viewModel::setExtraKeysHapticFeedback
                                )
                                RemoteViewerSettingsCard(
                                    settings = settings,
                                    onDefaultInputModeChange = viewModel::setDefaultInputMode,
                                    onTrackpadSensitivityChange = viewModel::setTrackpadSensitivity,
                                    onDefaultScalingModeChange = viewModel::setDefaultScalingMode,
                                    onAutoSyncClipboardChange = viewModel::setAutoSyncClipboard
                                )
                                SystemSecurityCard(
                                    settings = settings,
                                    onKeepSessionsInBackgroundChange = viewModel::setKeepSessionsInBackground,
                                    onRequireBiometricChange = ::onToggleBiometricLock
                                )
                                SyncDevicesCard(
                                    deviceName = syncUiState.localIdentity.deviceName,
                                    knownPeers = syncUiState.knownPeers,
                                    onDeviceNameChange = syncViewModel::setLocalDeviceName,
                                    onStartSync = syncViewModel::openSyncModal
                                )
                            }
                        }

                        ResetDefaultsFooter(
                            onRequestReset = viewModel::requestResetDefaults,
                            centered = true
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 640.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        NetworkConnectionsCard(
                            settings = settings,
                            knownHostsCount = uiState.knownHosts.size,
                            onConnectionTimeoutChange = viewModel::setConnectionTimeoutSec,
                            onKeepAliveChange = viewModel::setSshKeepAliveIntervalSec,
                            onStrictHostKeyChange = viewModel::setStrictHostKeyVerification,
                            onOpenKnownHosts = viewModel::openKnownHostsDialog,
                            onAutoTunnelChange = viewModel::setAutoSshTunnelForViewer,
                            onWolPortChange = viewModel::setWolPort
                        )
                        TelemetryPowerCard(
                            settings = settings,
                            onAutoPollingChange = viewModel::setAutoStatusPollingEnabled,
                            onTelemetryIntervalChange = viewModel::setTelemetryIntervalSec,
                            onPowerOnTimeoutChange = viewModel::setPowerOnWaitTimeoutSec
                        )
                        TerminalSettingsCard(
                            settings = settings,
                            onFontSizeChange = viewModel::setTerminalFontSizeSp,
                            onScrollbackChange = viewModel::setTerminalScrollbackLines,
                            onKeepScreenOnChange = viewModel::setKeepScreenOnDuringSession,
                            onHapticFeedbackChange = viewModel::setExtraKeysHapticFeedback
                        )
                        RemoteViewerSettingsCard(
                            settings = settings,
                            onDefaultInputModeChange = viewModel::setDefaultInputMode,
                            onTrackpadSensitivityChange = viewModel::setTrackpadSensitivity,
                            onDefaultScalingModeChange = viewModel::setDefaultScalingMode,
                            onAutoSyncClipboardChange = viewModel::setAutoSyncClipboard
                        )
                        SystemSecurityCard(
                            settings = settings,
                            onKeepSessionsInBackgroundChange = viewModel::setKeepSessionsInBackground,
                            onRequireBiometricChange = ::onToggleBiometricLock
                        )
                        SyncDevicesCard(
                            deviceName = syncUiState.localIdentity.deviceName,
                            knownPeers = syncUiState.knownPeers,
                            onDeviceNameChange = syncViewModel::setLocalDeviceName,
                            onStartSync = syncViewModel::openSyncModal
                        )
                        AboutAppCard()
                        ResetDefaultsFooter(
                            onRequestReset = viewModel::requestResetDefaults,
                            centered = false
                        )
                    }
                }
            }
        }
    }

    if (syncUiState.isModalOpen) {
        SyncModalScreen(
            sessionState = syncUiState.sessionState,
            onClose = syncViewModel::closeSyncModal,
            onRetryDiscovery = syncViewModel::retryDiscovery,
            onToggleCategory = syncViewModel::toggleCategory,
            onConnectDevice = syncViewModel::connectToDevice,
            onConnectManual = syncViewModel::connectManual,
            onBiometricVerified = syncViewModel::markBiometricVerified,
            onConfirmPairing = syncViewModel::confirmPairing,
            onUpdateResolution = syncViewModel::updateResolution,
            onQuickHostSide = syncViewModel::applyQuickSideForHostConflict,
            onQuickSettingsSide = syncViewModel::applyQuickSideForAllSettings,
            onProceedToConfirm = syncViewModel::proceedToCommitConfirmation,
            onConfirmCommit = syncViewModel::confirmCommit,
            onCancelSession = syncViewModel::cancelSession,
            onNotifyMessage = viewModel::notifyMessage
        )
    }
    }

    if (uiState.isKnownHostsDialogOpen) {
        KnownHostsDialog(
            knownHosts = uiState.knownHosts,
            onDeleteKnownHost = viewModel::deleteKnownHost,
            onRequestClearAll = viewModel::requestClearKnownHosts,
            onDismiss = viewModel::dismissKnownHostsDialog
        )
    }

    if (uiState.isClearKnownHostsConfirmOpen) {
        TesshConfirmDialog(
            title = "Limpiar Hosts Conocidos",
            message = "Se eliminarán las ${uiState.knownHosts.size} huellas SSH guardadas. La próxima conexión a cada servidor registrará su clave nuevamente.",
            confirmText = "Limpiar todos",
            onConfirm = viewModel::confirmClearKnownHosts,
            onDismiss = viewModel::dismissClearKnownHosts
        )
    }

    if (uiState.isResetDefaultsConfirmOpen) {
        TesshConfirmDialog(
            title = "Restaurar configuración",
            message = "Todos los ajustes de red, telemetría, terminal, viewer y seguridad volverán a sus valores predeterminados.",
            confirmText = "Restaurar",
            onConfirm = {
                if (settings.requireBiometricForCredentials) {
                    viewModel.dismissResetDefaults()
                    requestBiometricConfirmation(
                        title = "Restaurar configuración",
                        subtitle = "Confirma con tu huella o clave para restablecer los ajustes y desactivar el bloqueo biométrico"
                    ) {
                        viewModel.confirmResetDefaults()
                    }
                } else {
                    viewModel.confirmResetDefaults()
                }
            },
            onDismiss = viewModel::dismissResetDefaults
        )
    }
}

@Composable
private fun SettingsTopBar(
    isCompact: Boolean,
    showBackButton: Boolean,
    onBack: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BrandSurface,
        contentColor = BrandCream
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .defaultMinSize(minHeight = if (isCompact) 62.dp else 71.dp)
                    .padding(
                        horizontal = if (isCompact) 16.dp else 24.dp,
                        vertical = 12.dp
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (showBackButton) {
                    TesshIconSquareButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Volver",
                        onClick = onBack,
                        size = 40.dp
                    )
                } else {
                    Surface(
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = BrandCrimsonBg,
                        border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.45f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = BrandPrimary
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Configuración",
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        lineHeight = 22.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Preferencias de red, terminal, viewer y seguridad",
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = BrandBorder)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkConnectionsCard(
    settings: AppSettings,
    knownHostsCount: Int,
    onConnectionTimeoutChange: (Int) -> Unit,
    onKeepAliveChange: (Int) -> Unit,
    onStrictHostKeyChange: (Boolean) -> Unit,
    onOpenKnownHosts: () -> Unit,
    onAutoTunnelChange: (Boolean) -> Unit,
    onWolPortChange: (Int) -> Unit
) {
    var timeoutSlider by remember { mutableFloatStateOf(settings.connectionTimeoutSec.toFloat()) }
    LaunchedEffect(settings.connectionTimeoutSec) {
        if (timeoutSlider.roundToInt() != settings.connectionTimeoutSec) {
            timeoutSlider = settings.connectionTimeoutSec.toFloat()
        }
    }

    var wolPortInput by remember { mutableStateOf(settings.wolPort.toString()) }
    LaunchedEffect(settings.wolPort) {
        val parsed = wolPortInput.toIntOrNull()
        if (parsed != settings.wolPort) {
            wolPortInput = settings.wolPort.toString()
        }
    }

    SettingsSectionCard(
        title = "Red y Conexiones",
        icon = Icons.Rounded.Hub
    ) {
        // 1. Timeout de conexión (5s - 60s)
        SettingsSliderBlock(
            title = "Timeout de conexión",
            badgeText = "${timeoutSlider.roundToInt()}s",
            value = timeoutSlider,
            valueRange = 5f..60f,
            minLabel = "5s",
            maxLabel = "60s",
            onValueChange = { raw ->
                timeoutSlider = raw
                val rounded = raw.roundToInt().coerceIn(5, 60)
                if (rounded != settings.connectionTimeoutSec) {
                    onConnectionTimeoutChange(rounded)
                }
            }
        )

        SettingsItemDivider()

        // 2. Intervalo de Keepalive SSH
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsLabeledHeader(
                title = "Intervalo de Keepalive SSH",
                badgeText = if (settings.sshKeepAliveIntervalSec == 0) {
                    "OFF"
                } else {
                    "${settings.sshKeepAliveIntervalSec}s"
                },
                highlighted = settings.sshKeepAliveIntervalSec > 0
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KeepAliveOptions.forEach { sec ->
                    SettingsOptionChip(
                        label = if (sec == 0) "0s Desactivado" else "${sec}s",
                        selected = settings.sshKeepAliveIntervalSec == sec,
                        onClick = { onKeepAliveChange(sec) }
                    )
                }
            }
        }

        SettingsItemDivider()

        // 3. Verificación estricta de Host Key (TOFU) + Gestionar Hosts Conocidos
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSwitchRow(
                title = "Verificación estricta de Host Key (TOFU)",
                subtitle = "Alertar y bloquear si la huella del servidor cambia",
                checked = settings.strictHostKeyVerification,
                onCheckedChange = onStrictHostKeyChange
            )

            Surface(
                onClick = onOpenKnownHosts,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                shape = RoundedCornerShape(12.dp),
                color = BrandBg,
                contentColor = BrandCream,
                border = BorderStroke(1.dp, BrandBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = BrandPrimary
                    )
                    Text(
                        text = "Gestionar Hosts Conocidos",
                        modifier = Modifier.weight(1f),
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TesshBadge(
                        text = "$knownHostsCount",
                        highlighted = knownHostsCount > 0,
                        monospace = true
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = BrandMuted
                    )
                }
            }
        }

        SettingsItemDivider()

        // 4. Túnel SSH automático para Remote Viewer
        SettingsSwitchRow(
            title = "Túnel SSH automático para Remote Viewer",
            subtitle = "Usar túnel SSH cuando la URI sea local o falle la conexión directa",
            checked = settings.autoSshTunnelForViewer,
            onCheckedChange = onAutoTunnelChange
        )

        SettingsItemDivider()

        // 5. Puerto UDP Wake-on-LAN
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsLabeledHeader(
                title = "Puerto UDP Wake-on-LAN",
                badgeText = "UDP ${settings.wolPort}",
                highlighted = true
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsOptionChip(
                    label = "9",
                    selected = settings.wolPort == 9,
                    onClick = {
                        wolPortInput = "9"
                        onWolPortChange(9)
                    }
                )
                SettingsOptionChip(
                    label = "7",
                    selected = settings.wolPort == 7,
                    onClick = {
                        wolPortInput = "7"
                        onWolPortChange(7)
                    }
                )
                val parsedPort = wolPortInput.toIntOrNull()
                val isPortInvalid = wolPortInput.isNotEmpty() &&
                    (parsedPort == null || parsedPort !in 1..65535)
                TesshTextField(
                    value = wolPortInput,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(5)
                        wolPortInput = digits
                        val port = digits.toIntOrNull()
                        if (port != null && port in 1..65535) {
                            onWolPortChange(port)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    placeholder = "1–65535",
                    monospace = true,
                    isError = isPortInvalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TelemetryPowerCard(
    settings: AppSettings,
    onAutoPollingChange: (Boolean) -> Unit,
    onTelemetryIntervalChange: (Int) -> Unit,
    onPowerOnTimeoutChange: (Int) -> Unit
) {
    SettingsSectionCard(
        title = "Telemetría y Encendido",
        icon = Icons.Rounded.Memory
    ) {
        // 6. Sondeo automático de estado
        SettingsSwitchRow(
            title = "Sondeo automático de estado",
            subtitle = "Comprobar disponibilidad al abrir Equipos",
            checked = settings.autoStatusPollingEnabled,
            onCheckedChange = onAutoPollingChange
        )

        SettingsItemDivider()

        // 7. Intervalo de monitor CPU/RAM
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsLabeledHeader(
                title = "Intervalo de monitor CPU/RAM",
                badgeText = "${settings.telemetryIntervalSec}s",
                highlighted = true
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryIntervalOptions.forEach { sec ->
                    SettingsOptionChip(
                        label = "${sec}s",
                        selected = settings.telemetryIntervalSec == sec,
                        onClick = { onTelemetryIntervalChange(sec) }
                    )
                }
            }
        }

        SettingsItemDivider()

        // 8. Espera máxima tras encendido remoto
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsLabeledHeader(
                title = "Espera máxima tras encendido remoto",
                badgeText = "${settings.powerOnWaitTimeoutSec}s",
                highlighted = true
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PowerOnWaitOptions.forEach { sec ->
                    SettingsOptionChip(
                        label = "${sec}s",
                        selected = settings.powerOnWaitTimeoutSec == sec,
                        onClick = { onPowerOnTimeoutChange(sec) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TerminalSettingsCard(
    settings: AppSettings,
    onFontSizeChange: (Int) -> Unit,
    onScrollbackChange: (Int) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onHapticFeedbackChange: (Boolean) -> Unit
) {
    var fontSlider by remember { mutableFloatStateOf(settings.terminalFontSizeSp.toFloat()) }
    LaunchedEffect(settings.terminalFontSizeSp) {
        if (fontSlider.roundToInt() != settings.terminalFontSizeSp) {
            fontSlider = settings.terminalFontSizeSp.toFloat()
        }
    }

    val minFontSp = AppSettings.MIN_TERMINAL_FONT_SIZE_SP
    val maxFontSp = AppSettings.MAX_TERMINAL_FONT_SIZE_SP
    val previewFontSp = fontSlider.roundToInt().coerceIn(minFontSp, maxFontSp)

    SettingsSectionCard(
        title = "Terminal SSH",
        icon = Icons.Rounded.Terminal
    ) {
        // 9. Tamaño de fuente + Live Preview
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSliderBlock(
                title = "Tamaño de fuente",
                badgeText = "${previewFontSp}sp",
                value = fontSlider,
                valueRange = minFontSp.toFloat()..maxFontSp.toFloat(),
                minLabel = "${minFontSp}sp",
                maxLabel = "${maxFontSp}sp",
                onValueChange = { raw ->
                    fontSlider = raw
                    val rounded = raw.roundToInt().coerceIn(minFontSp, maxFontSp)
                    if (rounded != settings.terminalFontSizeSp) {
                        onFontSizeChange(rounded)
                    }
                }
            )

            // Live console preview in JetBrains Mono
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = BrandBg,
                border = BorderStroke(1.dp, BrandBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    color = BrandPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            ) {
                                append("root@proxmox")
                            }
                            withStyle(SpanStyle(color = BrandMuted)) {
                                append(":~$ ")
                            }
                            withStyle(SpanStyle(color = BrandCream)) {
                                append("ls -la")
                            }
                        },
                        style = TesshMonoStyles.console(previewFontSp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .width(7.dp)
                            .height((previewFontSp + 3).dp)
                            .background(BrandPrimary, RoundedCornerShape(1.dp))
                    )
                }
            }
        }

        SettingsItemDivider()

        // 10. Límite de historial (Scrollback)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsLabeledHeader(
                title = "Límite de historial (Scrollback)",
                badgeText = "${settings.terminalScrollbackLines} líneas",
                highlighted = true
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ScrollbackOptions.forEach { lines ->
                    SettingsOptionChip(
                        label = "$lines",
                        selected = settings.terminalScrollbackLines == lines,
                        onClick = { onScrollbackChange(lines) }
                    )
                }
            }
        }

        SettingsItemDivider()

        // 11. Mantener pantalla encendida
        SettingsSwitchRow(
            title = "Mantener pantalla encendida",
            subtitle = "Evitar reposo mientras haya una sesión activa",
            checked = settings.keepScreenOnDuringSession,
            onCheckedChange = onKeepScreenOnChange
        )

        SettingsItemDivider()

        // 12. Respuesta háptica en teclas extra
        SettingsSwitchRow(
            title = "Respuesta háptica en teclas extra",
            subtitle = "Vibración sutil al pulsar modificadores y teclas rápidas",
            checked = settings.extraKeysHapticFeedback,
            onCheckedChange = onHapticFeedbackChange
        )
    }
}

@Composable
private fun RemoteViewerSettingsCard(
    settings: AppSettings,
    onDefaultInputModeChange: (RemoteInputMode) -> Unit,
    onTrackpadSensitivityChange: (Float) -> Unit,
    onDefaultScalingModeChange: (ViewerScaleMode) -> Unit,
    onAutoSyncClipboardChange: (Boolean) -> Unit
) {
    var sensitivitySlider by remember { mutableFloatStateOf(settings.trackpadSensitivity) }
    LaunchedEffect(settings.trackpadSensitivity) {
        if (kotlin.math.abs(sensitivitySlider - settings.trackpadSensitivity) > 0.01f) {
            sensitivitySlider = settings.trackpadSensitivity
        }
    }

    val snappedSensitivity = ((sensitivitySlider * 20f).roundToInt() / 20f).coerceIn(0.5f, 2.5f)
    val sensitivityLabel = remember(snappedSensitivity) {
        String.format(Locale.US, "%.2fx", snappedSensitivity)
    }

    SettingsSectionCard(
        title = "Remote Viewer",
        icon = Icons.Rounded.DesktopWindows
    ) {
        // 13. Modo de entrada predeterminado
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Modo de entrada predeterminado",
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp
            )
            SettingsSegmentedSelector(
                options = listOf(
                    RemoteInputMode.TRACKPAD to "Trackpad",
                    RemoteInputMode.DIRECT to "Directo"
                ),
                selectedValue = settings.defaultInputMode,
                onSelect = onDefaultInputModeChange
            )
        }

        SettingsItemDivider()

        // 14. Sensibilidad del Trackpad
        SettingsSliderBlock(
            title = "Sensibilidad del Trackpad",
            badgeText = sensitivityLabel,
            value = sensitivitySlider,
            valueRange = 0.5f..2.5f,
            minLabel = "0.5x",
            maxLabel = "2.5x",
            onValueChange = { raw ->
                sensitivitySlider = raw
                val quantized = ((raw * 20f).roundToInt() / 20f).coerceIn(0.5f, 2.5f)
                if (kotlin.math.abs(quantized - settings.trackpadSensitivity) > 0.001f) {
                    onTrackpadSensitivityChange(quantized)
                }
            }
        )

        SettingsItemDivider()

        // 15. Escala predeterminada
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Escala predeterminada",
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp
            )
            SettingsSegmentedSelector(
                options = listOf(
                    ViewerScaleMode.FIT to "Ajustar",
                    ViewerScaleMode.NATIVE_1_TO_1 to "1:1 Nativo"
                ),
                selectedValue = settings.defaultScalingMode,
                onSelect = onDefaultScalingModeChange
            )
        }

        SettingsItemDivider()

        // 16. Sincronizar portapapeles automáticamente
        SettingsSwitchRow(
            title = "Sincronizar portapapeles automáticamente",
            subtitle = "Compartir texto entre el dispositivo y el escritorio remoto",
            checked = settings.autoSyncClipboard,
            onCheckedChange = onAutoSyncClipboardChange
        )
    }
}

@Composable
private fun SystemSecurityCard(
    settings: AppSettings,
    onKeepSessionsInBackgroundChange: (Boolean) -> Unit,
    onRequireBiometricChange: (Boolean) -> Unit
) {
    SettingsSectionCard(
        title = "Sistema y Seguridad",
        icon = Icons.Rounded.Security
    ) {
        // 17. Mantener sesiones en segundo plano
        SettingsSwitchRow(
            title = "Mantener sesiones en segundo plano",
            subtitle = "Activa notificación persistente del servicio",
            checked = settings.keepSessionsInBackground,
            onCheckedChange = onKeepSessionsInBackgroundChange
        )

        SettingsItemDivider()

        // 18. Bloqueo biométrico en Credenciales
        SettingsSwitchRow(
            title = "Bloqueo biométrico en Credenciales",
            subtitle = "Solicitar huella/rostro al editar contraseñas o copiar llaves",
            checked = settings.requireBiometricForCredentials,
            onCheckedChange = onRequireBiometricChange
        )
    }
}

@Composable
private fun SyncDevicesCard(
    deviceName: String,
    knownPeers: List<SyncPeerSummary>,
    onDeviceNameChange: (String) -> Unit,
    onStartSync: () -> Unit
) {
    var nameInput by remember { mutableStateOf(deviceName) }
    LaunchedEffect(deviceName) {
        if (deviceName.isNotBlank() && nameInput.isBlank()) {
            nameInput = deviceName
        }
    }

    SettingsSectionCard(
        title = "Sincronización entre dispositivos",
        icon = Icons.Rounded.Sync
    ) {
        Text(
            text = "Sincroniza de forma bidireccional equipos, contraseñas, claves SSH, snippets, hosts conocidos y ajustes por Wi-Fi local cifrado E2EE.",
            color = BrandMuted,
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )

        TesshTextField(
            value = nameInput,
            onValueChange = { raw ->
                nameInput = raw.take(40)
                if (nameInput.isNotBlank()) {
                    onDeviceNameChange(nameInput)
                }
            },
            label = "Nombre de este dispositivo",
            placeholder = "Ej. Pixel 9 o Tablet"
        )

        val lastPeer = knownPeers.firstOrNull()
        if (lastPeer != null) {
            val formatted = remember(lastPeer.lastSyncAt) {
                SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
                    .format(Date(lastPeer.lastSyncAt))
            }
            Text(
                text = "Última sincronización: ${lastPeer.peerDeviceName} ($formatted)",
                color = BrandMuted,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp
            )
        }

        TesshPrimaryButton(
            text = "Sincronizar dispositivos",
            onClick = onStartSync,
            modifier = Modifier.fillMaxWidth(),
            pillShape = false,
            leadingIcon = Icons.Rounded.Sync
        )
    }
}

@Composable
private fun ResetDefaultsFooter(
    onRequestReset: () -> Unit,
    centered: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 12.dp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart
    ) {
        TesshNeutralButton(
            text = "Restaurar configuración por defecto",
            onClick = onRequestReset,
            modifier = if (centered) Modifier.widthIn(min = 320.dp) else Modifier.fillMaxWidth(),
            leadingIcon = Icons.Rounded.RestartAlt
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    TesshCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier.size(32.dp),
                shape = RoundedCornerShape(10.dp),
                color = BrandCrimsonBg,
                border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.40f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = BrandPrimary
                    )
                }
            }
            Text(
                text = title,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                lineHeight = 18.sp
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
    }
}

@Composable
private fun AboutAppCard() {
    val context = LocalContext.current
    val appName = stringResource(R.string.app_name)
    val versionInfo = remember(context) { resolveAppVersionInfo(context) }

    SettingsSectionCard(
        icon = Icons.Rounded.Info,
        title = "Acerca de"
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TesshLogo(
                subtitle = "Control VM & SSH",
                showTile = true,
                tileSize = 40.dp,
                tileCornerRadius = 12.dp
            )
            TesshBadge(
                text = "v${versionInfo.versionName}",
                highlighted = true,
                monospace = true
            )
        }

        SettingsItemDivider()

        AboutInfoRow(label = "Aplicación", value = appName)
        AboutInfoRow(
            label = "Versión",
            value = "${versionInfo.versionName} (${versionInfo.versionCode})",
            monospace = true
        )
        AboutInfoRow(label = "Autor", value = "Exikun00")

        SettingsItemDivider()

        Text(
            text = "© 2026 Exikun00. Todos los derechos reservados.",
            color = BrandMuted,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = BrandMuted,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
        Text(
            text = value,
            color = BrandCream,
            fontFamily = if (monospace) JetBrainsMonoFontFamily else InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private data class AppVersionInfo(
    val versionName: String,
    val versionCode: Long
)

private fun resolveAppVersionInfo(context: Context): AppVersionInfo = runCatching {
    val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(0)
        )
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    AppVersionInfo(
        versionName = packageInfo.versionName ?: "1.0",
        versionCode = PackageInfoCompat.getLongVersionCode(packageInfo)
    )
}.getOrDefault(AppVersionInfo(versionName = "1.0", versionCode = 1L))

@Composable
private fun SettingsItemDivider() {
    HorizontalDivider(
        thickness = 1.dp,
        color = BrandBorder.copy(alpha = 0.60f)
    )
}

@Composable
private fun SettingsLabeledHeader(
    title: String,
    badgeText: String,
    highlighted: Boolean = true
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            color = BrandCream,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
        TesshBadge(
            text = badgeText,
            highlighted = highlighted,
            monospace = true
        )
    }
}

@Composable
private fun SettingsSliderBlock(
    title: String,
    badgeText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    minLabel: String,
    maxLabel: String,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsLabeledHeader(
            title = title,
            badgeText = badgeText,
            highlighted = true
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = BrandPrimary,
                activeTrackColor = BrandPrimary,
                inactiveTrackColor = BrandElevated,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent
            )
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = minLabel,
                color = BrandDim,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp
            )
            Text(
                text = maxLabel,
                color = BrandDim,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 46.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = BrandMuted,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = BrandCream,
                checkedTrackColor = BrandPrimary,
                checkedBorderColor = BrandPrimary,
                uncheckedThumbColor = BrandMuted,
                uncheckedTrackColor = BrandElevated,
                uncheckedBorderColor = BrandBorder
            )
        )
    }
}

@Composable
private fun SettingsOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (selected) BrandCrimsonBg else BrandElevated
    val borderColor = if (selected) BrandPrimary else BrandBorder
    val textColor = if (selected) BrandCream else BrandMuted

    Surface(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 38.dp),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        contentColor = textColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = textColor,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun <T> SettingsSegmentedSelector(
    options: List<Pair<T, String>>,
    selectedValue: T,
    onSelect: (T) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = BrandBg,
        border = BorderStroke(1.dp, BrandBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEach { (value, label) ->
                val isSelected = value == selectedValue
                Surface(
                    onClick = { onSelect(value) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 42.dp),
                    shape = RoundedCornerShape(9.dp),
                    color = if (isSelected) BrandCrimsonBg else Color.Transparent,
                    contentColor = if (isSelected) BrandCream else BrandMuted,
                    border = if (isSelected) {
                        BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.70f))
                    } else {
                        null
                    }
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) BrandCream else BrandMuted,
                            fontFamily = InterFontFamily,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
