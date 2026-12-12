package com.exikun00.tessh.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.SshSessionState
import com.exikun00.tessh.domain.model.SshSessionStatus
import com.exikun00.tessh.domain.model.toUserMessage
import com.exikun00.tessh.presentation.TerminalViewModel
import com.exikun00.tessh.ui.components.TesshConfirmDialog
import com.exikun00.tessh.ui.components.TesshEmptyState
import com.exikun00.tessh.ui.components.TesshIconSquareButton
import com.exikun00.tessh.ui.components.TesshModalSheetOrDialog
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.components.TesshStatusDot
import com.exikun00.tessh.ui.components.TesshTextField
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
fun TerminalScreen(
    widthSizeClass: WindowWidthSizeClass,
    isFullscreen: Boolean = false,
    onFullscreenChanged: (Boolean) -> Unit = {},
    viewModel: TerminalViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val view = LocalView.current

    val shouldKeepScreenOn = uiState.keepScreenOn && uiState.activeSession != null
    DisposableEffect(view, shouldKeepScreenOn) {
        val previous = view.keepScreenOn
        view.keepScreenOn = shouldKeepScreenOn
        onDispose {
            view.keepScreenOn = previous
        }
    }

    if (uiState.sessions.isEmpty() || uiState.activeSession == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BrandBg)
        ) {
            TesshEmptyState(
                icon = Icons.Rounded.Terminal,
                title = "Sin sesiones SSH activas",
                subtitle = "Conéctate a un equipo desde Equipos para abrir una terminal SSH interactiva.",
                primaryActionLabel = "Ir a Equipos",
                onPrimaryAction = viewModel::navigateToHosts
            )
        }
        return
    }

    val activeSession = uiState.activeSession!!
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact
    var scrollToBottomTrigger by remember { mutableLongStateOf(0L) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandBg)
            .then(
                if (isFullscreen) {
                    Modifier.windowInsetsPadding(
                        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
                    )
                } else {
                    Modifier
                }
            )
            .imePadding()
    ) {
        if (!isFullscreen) {
            TerminalTopSessionBar(
                sessions = uiState.sessions,
                activeSession = activeSession,
                isCompact = isCompact,
                onSelectSession = viewModel::selectSession,
                onCloseSession = viewModel::closeSession,
                onCloseActiveSession = viewModel::closeActiveSession,
                onReconnect = viewModel::reconnectActiveSession,
                onOpenViewer = viewModel::openViewerForActiveSession,
                onEnterFullscreen = { onFullscreenChanged(true) }
            )
        }

        TerminalSnippetsBar(
            snippets = uiState.snippets,
            isFullscreen = isFullscreen,
            onAddSnippetClick = viewModel::openAddSnippetModal,
            onRunSnippet = { snippet ->
                scrollToBottomTrigger++
                viewModel.runSnippet(snippet)
            },
            onDeleteSnippet = viewModel::requestDeleteSnippet,
            onExitFullscreen = { onFullscreenChanged(false) }
        )

        if (activeSession.status != SshSessionStatus.CONNECTED) {
            TerminalStatusBanner(
                session = activeSession,
                onReconnect = viewModel::reconnectActiveSession
            )
        }

        TerminalConsoleView(
            sessionId = activeSession.sessionId,
            screenBuffer = activeSession.screenBuffer,
            fontSizeSp = uiState.fontSizeSp,
            inputEnabled = activeSession.status == SshSessionStatus.CONNECTED,
            onDirectTextInput = viewModel::onDirectTextInput,
            onTerminalKeyPress = viewModel::onTerminalKeyPress,
            onPasteText = viewModel::onPasteText,
            onResizeTerminal = viewModel::resizeActiveTerminal,
            hapticEnabled = uiState.hapticFeedbackEnabled,
            scrollToBottomTrigger = scrollToBottomTrigger,
            onFontSizeChanged = viewModel::setFontSizeSp,
            onTextCopied = viewModel::notifyTextCopied,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )

        TerminalExtraKeysBar(
            widthSizeClass = widthSizeClass,
            stickyModifiers = uiState.stickyModifiers,
            hapticEnabled = uiState.hapticFeedbackEnabled,
            enabled = activeSession.status == SshSessionStatus.CONNECTED,
            onToggleShift = viewModel::toggleShift,
            onToggleCtrl = viewModel::toggleCtrl,
            onToggleAlt = viewModel::toggleAlt,
            onKeyPress = { key ->
                scrollToBottomTrigger++
                viewModel.onTerminalKeyPress(key)
            }
        )
    }

    if (uiState.isAddSnippetModalOpen) {
        AddSnippetModal(
            onSave = viewModel::addSnippet,
            onDismiss = viewModel::dismissAddSnippetModal
        )
    }

    uiState.snippetPendingDelete?.let { snippet ->
        TesshConfirmDialog(
            title = "Confirmar Eliminación",
            message = "¿Eliminar el atajo \"${snippet.label}\" (${snippet.command})?",
            confirmText = "Eliminar",
            cancelText = "Cancelar",
            onConfirm = viewModel::confirmDeleteSnippet,
            onDismiss = viewModel::dismissDeleteSnippet
        )
    }
}

@Composable
private fun TerminalTopSessionBar(
    sessions: List<SshSessionState>,
    activeSession: SshSessionState,
    isCompact: Boolean,
    onSelectSession: (String) -> Unit,
    onCloseSession: (String) -> Unit,
    onCloseActiveSession: () -> Unit,
    onReconnect: () -> Unit,
    onOpenViewer: () -> Unit,
    onEnterFullscreen: () -> Unit
) {
    val showReconnect = activeSession.status == SshSessionStatus.RECONNECTING ||
        activeSession.status == SshSessionStatus.DISCONNECTED ||
        activeSession.status == SshSessionStatus.ERROR
    val hasViewerUri = activeSession.effectiveViewerUri.isNotBlank()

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
                // Multi-session tabs
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(
                        items = sessions,
                        key = { it.sessionId }
                    ) { session ->
                        SessionSplitTab(
                            label = session.hostName,
                            isActive = session.sessionId == activeSession.sessionId,
                            isOnline = session.status == SshSessionStatus.CONNECTED,
                            onSelect = { onSelectSession(session.sessionId) },
                            onClose = { onCloseSession(session.sessionId) }
                        )
                    }
                }

                // Reconnect pill when reconnecting / disconnected / error
                if (showReconnect) {
                    Surface(
                        onClick = onReconnect,
                        modifier = Modifier.defaultMinSize(minHeight = 38.dp),
                        shape = CircleShape,
                        color = BrandCrimsonBg,
                        border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.65f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (activeSession.status == SshSessionStatus.RECONNECTING) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.8.dp,
                                    color = BrandPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Reconectar",
                                    tint = BrandPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            if (!isCompact) {
                                Text(
                                    text = "Reconectar",
                                    color = BrandCream,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Quick GUI / Remote Viewer button when active host has viewer URI
                if (hasViewerUri) {
                    Surface(
                        onClick = onOpenViewer,
                        modifier = Modifier.defaultMinSize(minHeight = 38.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = BrandElevated,
                        border = BorderStroke(1.dp, BrandBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = if (isCompact) 10.dp else 12.dp,
                                vertical = 8.dp
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DesktopWindows,
                                contentDescription = "Abrir Remote Viewer",
                                tint = BrandCream,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (isCompact) "GUI" else "Remote Viewer",
                                color = BrandCream,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Enter fullscreen button
                TesshIconSquareButton(
                    icon = Icons.Rounded.Fullscreen,
                    contentDescription = "Pantalla completa",
                    onClick = onEnterFullscreen,
                    size = 38.dp,
                    cornerRadius = 12.dp
                )

                // Close active session button
                if (isCompact) {
                    TesshIconSquareButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "Cerrar sesión activa",
                        onClick = onCloseActiveSession,
                        size = 38.dp,
                        cornerRadius = 12.dp
                    )
                } else {
                    Surface(
                        onClick = onCloseActiveSession,
                        modifier = Modifier.defaultMinSize(minHeight = 38.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = BrandElevated,
                        border = BorderStroke(1.dp, BrandBorder)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cerrar",
                                color = BrandCream,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                maxLines = 1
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
internal fun SessionSplitTab(
    label: String,
    isActive: Boolean,
    isOnline: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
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
    val dividerColor = if (isActive) {
        BrandCream.copy(alpha = 0.25f)
    } else {
        BrandBorder
    }

    Surface(
        modifier = modifier.height(38.dp),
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
private fun TerminalSnippetsBar(
    snippets: List<CommandSnippet>,
    isFullscreen: Boolean,
    onAddSnippetClick: () -> Unit,
    onRunSnippet: (CommandSnippet) -> Unit,
    onDeleteSnippet: (CommandSnippet) -> Unit,
    onExitFullscreen: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BrandBg)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LazyRow(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "add_snippet_cta") {
                    Surface(
                        onClick = onAddSnippetClick,
                        modifier = Modifier.height(34.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = BrandCrimsonBg,
                        border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = BrandPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Atajo",
                                color = BrandCream,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                items(
                    items = snippets,
                    key = { it.id }
                ) { snippet ->
                    SnippetSplitChip(
                        snippet = snippet,
                        onRun = { onRunSnippet(snippet) },
                        onDelete = { onDeleteSnippet(snippet) }
                    )
                }
            }

            if (isFullscreen) {
                Box(
                    modifier = Modifier.padding(end = 10.dp, top = 8.dp, bottom = 8.dp)
                ) {
                    TesshIconSquareButton(
                        icon = Icons.Rounded.FullscreenExit,
                        contentDescription = "Salir de pantalla completa",
                        onClick = onExitFullscreen,
                        size = 34.dp,
                        cornerRadius = 10.dp
                    )
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = BrandBorder)
    }
}

@Composable
private fun SnippetSplitChip(
    snippet: CommandSnippet,
    onRun: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier.height(34.dp),
        shape = RoundedCornerShape(10.dp),
        color = BrandElevated,
        border = BorderStroke(1.dp, BrandBorder)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clickable(onClick = onRun)
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = snippet.label,
                    color = BrandCream,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(16.dp)
                    .background(BrandBorder)
            )

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(30.dp)
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Eliminar atajo ${snippet.label}",
                    tint = BrandMuted,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun TerminalStatusBanner(
    session: SshSessionState,
    onReconnect: () -> Unit
) {
    val message = when (session.status) {
        SshSessionStatus.CONNECTING -> "Conectando a ${session.sshUser}@${session.effectiveIp}..."
        SshSessionStatus.RECONNECTING -> "Reconectando sesión SSH..."
        SshSessionStatus.DISCONNECTED -> session.error?.toUserMessage() ?: "Sesión SSH desconectada"
        SshSessionStatus.ERROR -> session.error?.toUserMessage() ?: "Error en la sesión SSH"
        SshSessionStatus.CONNECTED -> return
    }
    val showSpinner = session.status == SshSessionStatus.CONNECTING ||
        session.status == SshSessionStatus.RECONNECTING

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BrandCrimsonBg
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showSpinner) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = BrandPrimary
                    )
                } else {
                    TesshStatusDot(online = false, size = 7.dp)
                }

                Text(
                    text = message,
                    modifier = Modifier.weight(1f),
                    color = BrandCream,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (!showSpinner) {
                    Surface(
                        onClick = onReconnect,
                        shape = CircleShape,
                        color = BrandSurface,
                        border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = "Reconectar",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            color = BrandCream,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = BrandPrimary.copy(alpha = 0.35f))
        }
    }
}

@Composable
private fun AddSnippetModal(
    onSave: (label: String, command: String) -> Unit,
    onDismiss: () -> Unit
) {
    var label by rememberSaveable { mutableStateOf("") }
    var command by rememberSaveable { mutableStateOf("") }
    val canSubmit = label.isNotBlank() && command.isNotBlank()

    TesshModalSheetOrDialog(
        title = "Nuevo Atajo",
        subtitle = "Agrega un comando rápido para ejecutarlo con un toque en la terminal.",
        onDismissRequest = onDismiss,
        maxWidth = 440.dp,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TesshNeutralButton(
                    text = "Cancelar",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    pillShape = false
                )
                TesshPrimaryButton(
                    text = "Guardar Atajo",
                    onClick = { onSave(label, command) },
                    modifier = Modifier.weight(1f),
                    enabled = canSubmit,
                    pillShape = true
                )
            }
        }
    ) {
        TesshTextField(
            value = label,
            onValueChange = { label = it },
            label = "Nombre del atajo",
            placeholder = "Ej: docker ps",
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
        )

        TesshTextField(
            value = command,
            onValueChange = { command = it },
            label = "Comando",
            placeholder = "Ej: docker ps -a --format 'table {{.Names}}\\t{{.Status}}'",
            monospace = true,
            singleLine = false,
            maxLines = 3,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    if (canSubmit) {
                        onSave(label, command)
                    }
                }
            )
        )

        Spacer(modifier = Modifier.height(2.dp))
    }
}
