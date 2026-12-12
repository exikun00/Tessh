package com.exikun00.tessh.ui.viewer

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCombo
import com.exikun00.tessh.domain.model.RemoteMouseAction
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.model.ViewerSessionState
import com.exikun00.tessh.domain.model.ViewerSessionStatus
import kotlinx.coroutines.flow.StateFlow
import com.exikun00.tessh.presentation.RemoteViewerUiEvent
import com.exikun00.tessh.presentation.RemoteViewerUiState
import com.exikun00.tessh.presentation.RemoteViewerViewModel
import com.exikun00.tessh.presentation.ViewerCompatibleHost
import com.exikun00.tessh.presentation.ViewerHostAvailability
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshEmptyState
import com.exikun00.tessh.ui.components.TesshModalSheetOrDialog
import com.exikun00.tessh.ui.components.TesshMonochromeMouseKey
import com.exikun00.tessh.ui.components.TesshStatusDot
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

@Composable
fun RemoteViewerScreen(
    widthSizeClass: WindowWidthSizeClass,
    onFullscreenChanged: (Boolean) -> Unit,
    viewModel: RemoteViewerViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Sync fullscreen state with shell
    LaunchedEffect(uiState.isFullscreen) {
        onFullscreenChanged(uiState.isFullscreen)
    }

    BackHandler(enabled = uiState.isFullscreen) {
        viewModel.exitFullscreen()
    }

    DisposableEffect(Unit) {
        onDispose {
            onFullscreenChanged(false)
        }
    }

    // Handle one-off events (remote clipboard & orientation toggle)
    LaunchedEffect(viewModel, context) {
        viewModel.events.collect { event ->
            when (event) {
                is RemoteViewerUiEvent.RemoteClipboardReceived -> {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("TESSH Remote Viewer", event.text))
                }

                RemoteViewerUiEvent.RequestOrientationToggle -> {
                    val activity = context.findActivity()
                    if (activity != null) {
                        val isCurrentlyLandscape =
                            activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                        activity.requestedOrientation = if (isCurrentlyLandscape) {
                            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    }
                }

                is RemoteViewerUiEvent.ShowToast -> Unit
            }
        }
    }

    // Empty state
    if (uiState.sessions.isEmpty() || uiState.activeSession == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BrandBg)
        ) {
            TesshEmptyState(
                icon = Icons.Rounded.DesktopWindows,
                title = "Sin conexiones Remote Viewer",
                subtitle = "Elige una instancia compatible en línea o conéctate desde Equipos mediante SPICE o VNC.",
                secondaryActionLabel = "Elegir Instancia",
                onSecondaryAction = { viewModel.setInstancePickerOpen(true) },
                primaryActionLabel = "Ir a Equipos",
                onPrimaryAction = viewModel::navigateToHosts
            )

            if (uiState.isInstancePickerOpen) {
                EmptyStateInstancePickerModal(
                    hosts = uiState.compatibleOnlineHosts,
                    onSelectHost = viewModel::openHostInViewer,
                    onDismiss = { viewModel.setInstancePickerOpen(false) }
                )
            }
        }
        return
    }

    val activeSession = uiState.activeSession!!
    var clickPulse by remember { mutableLongStateOf(0L) }
    val sendMouseWithPulse: (RemoteMouseAction) -> Unit = { action ->
        if (action == RemoteMouseAction.LEFT_CLICK ||
            action == RemoteMouseAction.DOUBLE_CLICK ||
            action == RemoteMouseAction.RIGHT_CLICK
        ) {
            clickPulse = System.nanoTime()
        }
        viewModel.sendMouseAction(action)
    }

    if (uiState.isFullscreen) {
        ViewerFullscreenContent(
            widthSizeClass = widthSizeClass,
            uiState = uiState,
            activeSession = activeSession,
            frameBufferFlow = viewModel.activeFrameBuffer,
            clickPulse = clickPulse,
            onSendMouseAction = sendMouseWithPulse,
            onMoveCursorRelative = viewModel::moveCursorRelative,
            onMoveCursorAbsolute = viewModel::moveCursorAbsolute,
            onSendMouseActionAt = viewModel::sendMouseActionAt,
            onSendDirectText = viewModel::sendDirectText,
            onSendRibbonKey = viewModel::sendRibbonKey,
            onSendHardwareKeyTap = viewModel::sendHardwareKeyTap,
            onSendHardwareTextWithModifiers = viewModel::sendHardwareTextWithModifiers,
            onToggleInputMode = viewModel::toggleInputMode,
            onToggleKeyboard = viewModel::toggleKeyboard,
            onDismissKeyboard = viewModel::dismissKeyboard,
            onToggleFullscreenControls = viewModel::toggleFullscreenControls,
            onCloseActiveSession = viewModel::closeActiveSession,
            onExitFullscreen = viewModel::exitFullscreen,
            onReconnect = { viewModel.openHostInViewer(activeSession.hostId) }
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(BrandBg)
                .imePadding()
        ) {
            ViewerSessionTabsBar(
                sessions = uiState.sessions,
                activeSessionId = activeSession.sessionId,
                compatibleHosts = uiState.compatibleOnlineHosts,
                isInstancePickerOpen = uiState.isInstancePickerOpen,
                onSelectSession = viewModel::selectSession,
                onCloseSession = viewModel::closeSession,
                onSetInstancePickerOpen = viewModel::setInstancePickerOpen,
                onSelectCompatibleHost = viewModel::openHostInViewer
            )

            ViewerTopHudBar(
                widthSizeClass = widthSizeClass,
                session = activeSession,
                isKeyboardVisible = uiState.isKeyboardVisible,
                isExtraMenuOpen = uiState.isExtraMenuOpen,
                onToggleInputMode = viewModel::toggleInputMode,
                onToggleKeyboard = viewModel::toggleKeyboard,
                onEnterFullscreen = viewModel::enterFullscreen,
                onCloseActiveSession = viewModel::closeActiveSession,
                onSetExtraMenuOpen = viewModel::setExtraMenuOpen,
                onSendKeyCombo = viewModel::sendKeyCombo,
                onSyncClipboard = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    viewModel.syncClipboardToRemote(clipText)
                },
                onToggleScaleMode = viewModel::toggleScaleMode,
                onRotateScreen = viewModel::requestRotateScreen
            )

            if (uiState.isKeyboardVisible) {
                ViewerKeyboardRibbon(
                    widthSizeClass = widthSizeClass,
                    activeModifiers = uiState.activeRibbonModifiers,
                    hapticEnabled = uiState.hapticFeedbackEnabled,
                    onSendKey = viewModel::sendRibbonKey,
                    onDismissKeyboard = viewModel::dismissKeyboard
                )
            }

            ViewerCanvas(
                session = activeSession,
                frameBufferFlow = viewModel.activeFrameBuffer,
                isKeyboardVisible = uiState.isKeyboardVisible,
                externalClickPulse = clickPulse,
                onMoveCursorRelative = viewModel::moveCursorRelative,
                onMoveCursorAbsolute = viewModel::moveCursorAbsolute,
                onSendMouseAction = viewModel::sendMouseAction,
                onSendMouseActionAt = viewModel::sendMouseActionAt,
                onSendDirectText = viewModel::sendDirectText,
                onSendRibbonKey = viewModel::sendRibbonKey,
                onSendHardwareKeyTap = viewModel::sendHardwareKeyTap,
                onSendHardwareTextWithModifiers = viewModel::sendHardwareTextWithModifiers,
                onDismissKeyboard = viewModel::dismissKeyboard,
                onReconnect = { viewModel.openHostInViewer(activeSession.hostId) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            ViewerBottomMouseBar(
                widthSizeClass = widthSizeClass,
                hapticEnabled = uiState.hapticFeedbackEnabled,
                onMouseAction = sendMouseWithPulse
            )
        }
    }
}

@Composable
private fun ViewerSessionTabsBar(
    sessions: List<ViewerSessionState>,
    activeSessionId: String,
    compatibleHosts: List<ViewerCompatibleHost>,
    isInstancePickerOpen: Boolean,
    onSelectSession: (String) -> Unit,
    onCloseSession: (String) -> Unit,
    onSetInstancePickerOpen: (Boolean) -> Unit,
    onSelectCompatibleHost: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BrandSurface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(
                        items = sessions,
                        key = { it.sessionId }
                    ) { session ->
                        ViewerSplitTab(
                            label = session.hostName,
                            isActive = session.sessionId == activeSessionId,
                            isOnline = session.status == ViewerSessionStatus.CONNECTED,
                            onSelect = { onSelectSession(session.sessionId) },
                            onClose = { onCloseSession(session.sessionId) }
                        )
                    }
                }

                // + Instancia button + popover dropdown
                Box {
                    Surface(
                        onClick = { onSetInstancePickerOpen(!isInstancePickerOpen) },
                        modifier = Modifier.defaultMinSize(minHeight = 38.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = BrandElevated,
                        border = BorderStroke(1.dp, BrandBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = BrandCream,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Instancia",
                                color = BrandCream,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = isInstancePickerOpen,
                        onDismissRequest = { onSetInstancePickerOpen(false) },
                        modifier = Modifier.widthIn(min = 270.dp, max = 320.dp),
                        shape = RoundedCornerShape(16.dp),
                        containerColor = BrandElevated,
                        border = BorderStroke(1.dp, BrandBorder)
                    ) {
                        Text(
                            text = "INSTANCIAS CON REMOTE VIEWER",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            color = BrandMuted,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.6.sp
                        )
                        HorizontalDivider(thickness = 1.dp, color = BrandBorder.copy(alpha = 0.7f))

                        if (compatibleHosts.isEmpty()) {
                            Text(
                                text = "No hay equipos en línea con URI de Remote Viewer.",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                                color = BrandMuted,
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp
                            )
                        } else {
                            compatibleHosts.forEach { item ->
                                InstancePickerRow(
                                    item = item,
                                    onClick = { onSelectCompatibleHost(item.host.id) }
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = BrandBorder)
        }
    }
}

@Composable
private fun InstancePickerRow(
    item: ViewerCompatibleHost,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = item.host.name,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.resolvedEndpoint.viewerUri,
                color = BrandMuted,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        InstanceAvailabilityPill(availability = item.availability)
    }
}

@Composable
private fun InstanceAvailabilityPill(availability: ViewerHostAvailability) {
    val label = when (availability) {
        ViewerHostAvailability.ACTIVE -> "Activa"
        ViewerHostAvailability.OPEN -> "Abierta"
        ViewerHostAvailability.AVAILABLE -> "Abrir"
    }
    val containerColor = when (availability) {
        ViewerHostAvailability.ACTIVE -> BrandPrimary
        ViewerHostAvailability.OPEN -> BrandCrimsonBg
        ViewerHostAvailability.AVAILABLE -> BrandSurface
    }
    val borderColor = when (availability) {
        ViewerHostAvailability.ACTIVE -> BrandPrimary
        ViewerHostAvailability.OPEN -> BrandPrimary.copy(alpha = 0.55f)
        ViewerHostAvailability.AVAILABLE -> BrandBorder
    }
    val textColor = when (availability) {
        ViewerHostAvailability.ACTIVE -> BrandCream
        ViewerHostAvailability.OPEN -> BrandCream
        ViewerHostAvailability.AVAILABLE -> BrandCream
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            color = textColor,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun EmptyStateInstancePickerModal(
    hosts: List<ViewerCompatibleHost>,
    onSelectHost: (String) -> Unit,
    onDismiss: () -> Unit
) {
    TesshModalSheetOrDialog(
        title = "Instancias con Remote Viewer",
        subtitle = "Selecciona un equipo en línea con SPICE o VNC para abrir su escritorio.",
        onDismissRequest = onDismiss,
        maxWidth = 440.dp
    ) {
        if (hosts.isEmpty()) {
            Text(
                text = "No hay equipos en línea con URI de Remote Viewer configurada.",
                color = BrandMuted,
                fontFamily = InterFontFamily,
                fontSize = 13.sp
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                hosts.forEach { item ->
                    Surface(
                        onClick = { onSelectHost(item.host.id) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = BrandElevated,
                        border = BorderStroke(1.dp, BrandBorder)
                    ) {
                        InstancePickerRow(
                            item = item,
                            onClick = { onSelectHost(item.host.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerSplitTab(
    label: String,
    isActive: Boolean,
    isOnline: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit
) {
    val containerColor = if (isActive) BrandPrimary else BrandElevated
    val border = if (isActive) null else BorderStroke(1.dp, BrandBorder)
    val textColor = if (isActive) BrandCream else BrandMuted
    val dotColor = when {
        isActive && isOnline -> BrandCream
        isActive -> BrandCream.copy(alpha = 0.55f)
        isOnline -> BrandPrimary
        else -> BrandDim
    }
    val dividerColor = if (isActive) BrandCream.copy(alpha = 0.25f) else BrandBorder

    Surface(
        modifier = Modifier.height(38.dp),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = border
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .clickable(onClick = onSelect)
                    .padding(start = 11.dp, end = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = label,
                    color = textColor,
                    fontFamily = InterFontFamily,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(18.dp)
                    .background(dividerColor)
            )

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(34.dp)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Cerrar pestaña $label",
                    tint = textColor,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun ViewerTopHudBar(
    widthSizeClass: WindowWidthSizeClass,
    session: ViewerSessionState,
    isKeyboardVisible: Boolean,
    isExtraMenuOpen: Boolean,
    onToggleInputMode: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onCloseActiveSession: () -> Unit,
    onSetExtraMenuOpen: (Boolean) -> Unit,
    onSendKeyCombo: (RemoteKeyCombo) -> Unit,
    onSyncClipboard: () -> Unit,
    onToggleScaleMode: () -> Unit,
    onRotateScreen: () -> Unit
) {
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact
    val isTrackpad = session.inputMode == RemoteInputMode.TRACKPAD
    val modeLabel = if (isTrackpad) "Trackpad" else "Directo"
    val modeIcon = if (isTrackpad) Icons.Rounded.NearMe else Icons.Rounded.TouchApp

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BrandSurface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Active session identity
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TesshStatusDot(
                        online = session.status == ViewerSessionStatus.CONNECTED,
                        size = 8.dp
                    )

                    if (isCompact) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = session.hostName,
                                color = BrandCream,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = session.effectiveUri,
                                color = BrandMuted,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = session.hostName,
                                color = BrandCream,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "•",
                                color = BrandDim,
                                fontSize = 12.sp
                            )
                            Text(
                                text = session.effectiveUri,
                                color = BrandMuted,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (session.isTunneled) {
                                TesshBadge(text = "SSH", highlighted = false, monospace = true)
                            }
                        }
                    }
                }

                // Monochrome HUD controls
                HudControlButton(
                    icon = modeIcon,
                    label = modeLabel,
                    contentDescription = "Cambiar modo de entrada: $modeLabel",
                    isInverted = false,
                    onClick = onToggleInputMode
                )

                HudControlButton(
                    icon = Icons.Rounded.Keyboard,
                    label = if (isCompact) null else "Teclado",
                    contentDescription = "Alternar teclado remoto",
                    isInverted = isKeyboardVisible,
                    onClick = onToggleKeyboard
                )

                HudControlButton(
                    icon = Icons.Rounded.Fullscreen,
                    label = if (isCompact) null else "Completa",
                    contentDescription = "Pantalla completa",
                    isInverted = false,
                    onClick = onEnterFullscreen
                )

                HudControlButton(
                    icon = Icons.Rounded.Close,
                    label = null,
                    contentDescription = "Cerrar sesión Remote Viewer",
                    isInverted = false,
                    onClick = onCloseActiveSession
                )

                // Extra menu (⋮)
                Box {
                    HudControlButton(
                        icon = Icons.Rounded.MoreVert,
                        label = null,
                        contentDescription = "Más opciones de Remote Viewer",
                        isInverted = isExtraMenuOpen,
                        onClick = { onSetExtraMenuOpen(!isExtraMenuOpen) }
                    )

                    DropdownMenu(
                        expanded = isExtraMenuOpen,
                        onDismissRequest = { onSetExtraMenuOpen(false) },
                        modifier = Modifier.widthIn(min = 228.dp),
                        shape = RoundedCornerShape(16.dp),
                        containerColor = BrandElevated,
                        border = BorderStroke(1.dp, BrandBorder)
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Enviar Ctrl + Alt + Supr",
                                    color = BrandCream,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp
                                )
                            },
                            onClick = { onSendKeyCombo(RemoteKeyCombo.CTRL_ALT_DEL) }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Cambiar Ventana (Alt+Tab)",
                                    color = BrandCream,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp
                                )
                            },
                            onClick = { onSendKeyCombo(RemoteKeyCombo.ALT_TAB) }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Sincronizar Portapapeles",
                                    color = BrandCream,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp
                                )
                            },
                            onClick = onSyncClipboard
                        )
                        DropdownMenuItem(
                            text = {
                                val scaleText = if (session.scaleMode == ViewerScaleMode.FIT) {
                                    "Ajustar"
                                } else {
                                    "1:1 Nativo"
                                }
                                Text(
                                    text = buildAnnotatedString {
                                        withStyle(SpanStyle(color = BrandCream)) {
                                            append("Escala: ")
                                        }
                                        withStyle(
                                            SpanStyle(
                                                color = BrandPrimary,
                                                fontWeight = FontWeight.Bold
                                            )
                                        ) {
                                            append(scaleText)
                                        }
                                    },
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.sp
                                )
                            },
                            onClick = onToggleScaleMode
                        )
                        if (isCompact) {
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = BrandBorder.copy(alpha = 0.65f)
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Rotar Pantalla",
                                        color = BrandCream,
                                        fontFamily = InterFontFamily,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 13.sp
                                    )
                                },
                                onClick = onRotateScreen
                            )
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = BrandBorder)
        }
    }
}

@Composable
private fun HudControlButton(
    icon: ImageVector,
    label: String?,
    contentDescription: String,
    isInverted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (isInverted) BrandCream else BrandElevated
    val contentColor = if (isInverted) BrandBg else BrandCream
    val borderColor = if (isInverted) BrandCream else BrandBorder

    Surface(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minWidth = 38.dp, minHeight = 38.dp),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (label != null) 10.dp else 9.dp,
                vertical = 8.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
            if (label != null) {
                Text(
                    text = label,
                    color = contentColor,
                    fontFamily = InterFontFamily,
                    fontWeight = if (isInverted) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ViewerBottomMouseBar(
    widthSizeClass: WindowWidthSizeClass,
    hapticEnabled: Boolean,
    onMouseAction: (RemoteMouseAction) -> Unit
) {
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BrandSurface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 1.dp, color = BrandBorder)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = if (isCompact) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxWidth()
                    },
                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TesshMonochromeMouseKey(
                        label = if (isCompact) "Izq" else "Clic Izquierdo",
                        onClick = { onMouseAction(RemoteMouseAction.LEFT_CLICK) },
                        modifier = Modifier.weight(1f),
                        hapticEnabled = hapticEnabled,
                        minHeight = 44.dp,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    )
                    TesshMonochromeMouseKey(
                        label = if (isCompact) "Doble" else "Doble Clic",
                        onClick = { onMouseAction(RemoteMouseAction.DOUBLE_CLICK) },
                        modifier = Modifier.weight(1f),
                        hapticEnabled = hapticEnabled,
                        minHeight = 44.dp,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    )
                    TesshMonochromeMouseKey(
                        label = if (isCompact) "Der" else "Clic Derecho",
                        onClick = { onMouseAction(RemoteMouseAction.RIGHT_CLICK) },
                        modifier = Modifier.weight(1f),
                        hapticEnabled = hapticEnabled,
                        minHeight = 44.dp,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    )
                    TesshMonochromeMouseKey(
                        label = if (isCompact) "Scr ↑" else "Scroll ↑",
                        onClick = { onMouseAction(RemoteMouseAction.SCROLL_UP) },
                        modifier = Modifier.weight(1f),
                        hapticEnabled = hapticEnabled,
                        minHeight = 44.dp,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    )
                    TesshMonochromeMouseKey(
                        label = if (isCompact) "Scr ↓" else "Scroll ↓",
                        onClick = { onMouseAction(RemoteMouseAction.SCROLL_DOWN) },
                        modifier = Modifier.weight(1f),
                        hapticEnabled = hapticEnabled,
                        minHeight = 44.dp,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerFullscreenContent(
    widthSizeClass: WindowWidthSizeClass,
    uiState: RemoteViewerUiState,
    activeSession: ViewerSessionState,
    frameBufferFlow: StateFlow<ViewerFrameBuffer?>,
    clickPulse: Long,
    onSendMouseAction: (RemoteMouseAction) -> Unit,
    onMoveCursorRelative: (Float, Float) -> Unit,
    onMoveCursorAbsolute: (Float, Float) -> Unit,
    onSendMouseActionAt: (RemoteMouseAction, Float, Float) -> Unit,
    onSendDirectText: (String) -> Unit,
    onSendRibbonKey: (com.exikun00.tessh.domain.model.RemoteKeyCode) -> Unit,
    onSendHardwareKeyTap: (com.exikun00.tessh.domain.model.RemoteKeyCode, Set<com.exikun00.tessh.domain.model.RemoteKeyCode>) -> Unit,
    onSendHardwareTextWithModifiers: (String, Set<com.exikun00.tessh.domain.model.RemoteKeyCode>) -> Unit,
    onToggleInputMode: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onDismissKeyboard: () -> Unit,
    onToggleFullscreenControls: () -> Unit,
    onCloseActiveSession: () -> Unit,
    onExitFullscreen: () -> Unit,
    onReconnect: () -> Unit
) {
    val translucentSurface = BrandSurface.copy(alpha = 0.85f)
    val modeLabel = if (activeSession.inputMode == RemoteInputMode.TRACKPAD) {
        "Trackpad"
    } else {
        "Directo"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandBg)
            .imePadding()
    ) {
        ViewerCanvas(
            session = activeSession,
            frameBufferFlow = frameBufferFlow,
            isKeyboardVisible = uiState.isKeyboardVisible,
            externalClickPulse = clickPulse,
            onMoveCursorRelative = onMoveCursorRelative,
            onMoveCursorAbsolute = onMoveCursorAbsolute,
            onSendMouseAction = onSendMouseAction,
            onSendMouseActionAt = onSendMouseActionAt,
            onSendDirectText = onSendDirectText,
            onSendRibbonKey = onSendRibbonKey,
            onSendHardwareKeyTap = onSendHardwareKeyTap,
            onSendHardwareTextWithModifiers = onSendHardwareTextWithModifiers,
            onDismissKeyboard = onDismissKeyboard,
            onReconnect = onReconnect,
            modifier = Modifier.fillMaxSize()
        )

        // Top-right translucent floating buttons (Ocultar/Controles, Desconectar, Salir)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 38.dp, end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FullscreenFloatingPillButton(
                label = if (uiState.isFullscreenControlsVisible) "Ocultar" else "Controles",
                icon = null,
                containerColor = translucentSurface,
                onClick = onToggleFullscreenControls
            )
            FullscreenFloatingPillButton(
                label = "Desconectar",
                icon = null,
                containerColor = translucentSurface,
                onClick = onCloseActiveSession
            )
            FullscreenFloatingPillButton(
                label = "Salir",
                icon = Icons.Rounded.FullscreenExit,
                containerColor = translucentSurface,
                onClick = onExitFullscreen
            )
        }

        // Bottom floating keyboard ribbon + centered 7-action dock (maxWidth 672.dp, 16.dp radius)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (uiState.isKeyboardVisible) {
                ViewerKeyboardRibbon(
                    widthSizeClass = widthSizeClass,
                    activeModifiers = uiState.activeRibbonModifiers,
                    hapticEnabled = uiState.hapticFeedbackEnabled,
                    onSendKey = onSendRibbonKey,
                    onDismissKeyboard = onDismissKeyboard,
                    floatingOverlay = true,
                    modifier = Modifier.widthIn(max = 672.dp)
                )
            }

            if (uiState.isFullscreenControlsVisible) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 672.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = translucentSurface,
                    border = BorderStroke(1.dp, BrandBorder),
                    shadowElevation = 10.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TesshMonochromeMouseKey(
                            label = "Izq",
                            onClick = { onSendMouseAction(RemoteMouseAction.LEFT_CLICK) },
                            modifier = Modifier.weight(1f),
                            hapticEnabled = uiState.hapticFeedbackEnabled,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        )
                        TesshMonochromeMouseKey(
                            label = "Doble",
                            onClick = { onSendMouseAction(RemoteMouseAction.DOUBLE_CLICK) },
                            modifier = Modifier.weight(1f),
                            hapticEnabled = uiState.hapticFeedbackEnabled,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        )
                        TesshMonochromeMouseKey(
                            label = "Der",
                            onClick = { onSendMouseAction(RemoteMouseAction.RIGHT_CLICK) },
                            modifier = Modifier.weight(1f),
                            hapticEnabled = uiState.hapticFeedbackEnabled,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        )
                        TesshMonochromeMouseKey(
                            label = "Scr ↑",
                            onClick = { onSendMouseAction(RemoteMouseAction.SCROLL_UP) },
                            modifier = Modifier.weight(1f),
                            hapticEnabled = uiState.hapticFeedbackEnabled,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        )
                        TesshMonochromeMouseKey(
                            label = "Scr ↓",
                            onClick = { onSendMouseAction(RemoteMouseAction.SCROLL_DOWN) },
                            modifier = Modifier.weight(1f),
                            hapticEnabled = uiState.hapticFeedbackEnabled,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        )
                        TesshMonochromeMouseKey(
                            label = modeLabel,
                            onClick = onToggleInputMode,
                            modifier = Modifier.weight(1.25f),
                            hapticEnabled = uiState.hapticFeedbackEnabled,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        )
                        TesshMonochromeMouseKey(
                            label = "Teclado",
                            onClick = onToggleKeyboard,
                            modifier = Modifier.weight(1.15f),
                            isActive = uiState.isKeyboardVisible,
                            hapticEnabled = uiState.hapticFeedbackEnabled,
                            minHeight = 42.dp,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FullscreenFloatingPillButton(
    label: String,
    icon: ImageVector?,
    containerColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(minHeight = 38.dp),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        contentColor = BrandCream,
        border = BorderStroke(1.dp, BrandBorder),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = BrandCream,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
