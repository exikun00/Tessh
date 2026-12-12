package com.exikun00.tessh.ui.navigation

import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exikun00.tessh.presentation.HostsViewModel
import com.exikun00.tessh.presentation.MainUiEvent
import com.exikun00.tessh.presentation.MainViewModel
import com.exikun00.tessh.presentation.TesshTab
import com.exikun00.tessh.ui.components.TesshLogoTile
import com.exikun00.tessh.ui.components.TesshToastHost
import com.exikun00.tessh.ui.components.findFragmentActivity
import com.exikun00.tessh.ui.credentials.CredentialsScreen
import com.exikun00.tessh.ui.hosts.EquiposScreen
import com.exikun00.tessh.ui.settings.SettingsScreen
import com.exikun00.tessh.ui.terminal.TerminalScreen
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.BrandSurface
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily
import com.exikun00.tessh.ui.viewer.RemoteViewerScreen

private data class NavDestination(
    val tab: TesshTab,
    val label: String,
    val icon: ImageVector
)

private val PrimaryDestinations = listOf(
    NavDestination(TesshTab.HOSTS, "Equipos", Icons.Rounded.Dns),
    NavDestination(TesshTab.TERMINAL, "Terminal", Icons.Rounded.Terminal),
    NavDestination(TesshTab.VIEWER, "Viewer", Icons.Rounded.DesktopWindows),
    NavDestination(TesshTab.CREDENTIALS, "Credenciales", Icons.Rounded.Key)
)

@Composable
fun TesshApp(
    windowSizeClass: WindowSizeClass,
    mainViewModel: MainViewModel = hiltViewModel(),
    hostsViewModel: HostsViewModel = hiltViewModel()
) {
    val mainUiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    val widthSizeClass = windowSizeClass.widthSizeClass
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact

    var isViewerFullscreen by rememberSaveable { mutableStateOf(false) }
    var isTerminalFullscreen by rememberSaveable { mutableStateOf(false) }
    var currentToast by remember { mutableStateOf<String?>(null) }

    // Ensure fullscreen never persists if user navigates away, opens Settings, or closes all SSH sessions.
    LaunchedEffect(
        mainUiState.selectedTab,
        mainUiState.isSettingsOpen,
        mainUiState.activeSshSessionCount
    ) {
        if (mainUiState.selectedTab != TesshTab.VIEWER || mainUiState.isSettingsOpen) {
            isViewerFullscreen = false
        }
        if (mainUiState.selectedTab != TesshTab.TERMINAL ||
            mainUiState.isSettingsOpen ||
            mainUiState.activeSshSessionCount == 0
        ) {
            isTerminalFullscreen = false
        }
    }

    // Collect global toast notifications from MainViewModel.
    LaunchedEffect(mainViewModel) {
        mainViewModel.events.collect { event ->
            when (event) {
                is MainUiEvent.ShowToast -> {
                    currentToast = event.message
                }
            }
        }
    }

    // Exit terminal fullscreen on system back press.
    BackHandler(enabled = isTerminalFullscreen) {
        isTerminalFullscreen = false
    }

    // Close Settings on system back press.
    BackHandler(enabled = mainUiState.isSettingsOpen) {
        mainViewModel.closeSettings()
    }

    // Sync FLAG_KEEP_SCREEN_ON with MainUiState.keepScreenOn.
    KeepScreenOnEffect(keepScreenOn = mainUiState.keepScreenOn)

    val isAnyFullscreen = isViewerFullscreen || isTerminalFullscreen

    // Sync Android immersive fullscreen (locking landscape only for Remote Viewer).
    ImmersiveFullscreenEffect(
        isFullscreen = isAnyFullscreen,
        lockLandscape = isViewerFullscreen
    )

    val onSelectTab: (TesshTab) -> Unit = { tab ->
        if (tab != TesshTab.VIEWER) {
            isViewerFullscreen = false
        }
        if (tab != TesshTab.TERMINAL) {
            isTerminalFullscreen = false
        }
        mainViewModel.selectTab(tab)
    }

    val onOpenSettings: () -> Unit = {
        isViewerFullscreen = false
        isTerminalFullscreen = false
        mainViewModel.openSettings()
    }

    val onRailAddHost: () -> Unit = {
        isViewerFullscreen = false
        isTerminalFullscreen = false
        mainViewModel.selectTab(TesshTab.HOSTS)
        hostsViewModel.openAddHostModal()
    }

    val showPhoneBottomBar = isCompact && !mainUiState.isSettingsOpen && !isAnyFullscreen

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandBg)
    ) {
        if (isCompact) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = BrandBg,
                contentColor = BrandCream,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (showPhoneBottomBar) {
                        TesshBottomNavBar(
                            selectedTab = mainUiState.selectedTab,
                            activeSshCount = mainUiState.activeSshSessionCount,
                            activeViewerCount = mainUiState.activeViewerSessionCount,
                            onSelectTab = onSelectTab
                        )
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                ) {
                    TesshScreenContent(
                        widthSizeClass = widthSizeClass,
                        selectedTab = mainUiState.selectedTab,
                        isSettingsOpen = mainUiState.isSettingsOpen,
                        activeSshCount = mainUiState.activeSshSessionCount,
                        activeViewerCount = mainUiState.activeViewerSessionCount,
                        isViewerFullscreen = isViewerFullscreen,
                        isTerminalFullscreen = isTerminalFullscreen,
                        showSettingsBackButton = true,
                        onOpenSettings = onOpenSettings,
                        onCloseSettings = mainViewModel::closeSettings,
                        onViewerFullscreenChanged = { isViewerFullscreen = it },
                        onTerminalFullscreenChanged = { isTerminalFullscreen = it },
                        hostsViewModel = hostsViewModel
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(BrandBg)
            ) {
                if (!isAnyFullscreen) {
                    TesshNavigationRail(
                        selectedTab = mainUiState.selectedTab,
                        isSettingsOpen = mainUiState.isSettingsOpen,
                        activeSshCount = mainUiState.activeSshSessionCount,
                        activeViewerCount = mainUiState.activeViewerSessionCount,
                        onAddHostClick = onRailAddHost,
                        onSelectTab = onSelectTab,
                        onSettingsClick = {
                            if (mainUiState.isSettingsOpen) {
                                mainViewModel.closeSettings()
                            } else {
                                onOpenSettings()
                            }
                        }
                    )
                }

                val tabletNavBarInsetBg = when {
                    mainUiState.isSettingsOpen || isAnyFullscreen -> BrandBg
                    mainUiState.selectedTab == TesshTab.TERMINAL && mainUiState.activeSshSessionCount > 0 -> BrandSurface
                    mainUiState.selectedTab == TesshTab.VIEWER && mainUiState.activeViewerSessionCount > 0 -> BrandSurface
                    else -> BrandBg
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(tabletNavBarInsetBg)
                        .then(
                            if (!isAnyFullscreen && !mainUiState.isSettingsOpen) {
                                Modifier.navigationBarsPadding()
                            } else {
                                Modifier
                            }
                        )
                ) {
                    TesshScreenContent(
                        widthSizeClass = widthSizeClass,
                        selectedTab = mainUiState.selectedTab,
                        isSettingsOpen = mainUiState.isSettingsOpen,
                        activeSshCount = mainUiState.activeSshSessionCount,
                        activeViewerCount = mainUiState.activeViewerSessionCount,
                        isViewerFullscreen = isViewerFullscreen,
                        isTerminalFullscreen = isTerminalFullscreen,
                        showSettingsBackButton = false,
                        onOpenSettings = onOpenSettings,
                        onCloseSettings = mainViewModel::closeSettings,
                        onViewerFullscreenChanged = { isViewerFullscreen = it },
                        onTerminalFullscreenChanged = { isTerminalFullscreen = it },
                        hostsViewModel = hostsViewModel
                    )
                }
            }
        }

        // Global Auth Prompt Modal
        mainUiState.authPrompt?.let { promptState ->
            GlobalAuthPromptModal(
                state = promptState,
                onSubmit = mainViewModel::submitAuthPrompt,
                onDismiss = mainViewModel::dismissAuthPrompt
            )
        }

        // Global Host Key Mismatch Warning Dialog
        mainUiState.hostKeyWarning?.let { warningState ->
            GlobalHostKeyWarningDialog(
                state = warningState,
                onAccept = mainViewModel::acceptHostKeyWarning,
                onDismiss = mainViewModel::dismissHostKeyWarning
            )
        }

        // Global Floating Toast Host anchored cleanly above bottom bars & interactive controls
        val toastBottomOffset = when {
            isViewerFullscreen -> 86.dp
            isTerminalFullscreen -> if (widthSizeClass == WindowWidthSizeClass.Expanded) 64.dp else 108.dp
            showPhoneBottomBar -> when (mainUiState.selectedTab) {
                TesshTab.TERMINAL -> 168.dp
                TesshTab.VIEWER -> 134.dp
                TesshTab.HOSTS, TesshTab.CREDENTIALS -> 76.dp
            }
            !isCompact && !mainUiState.isSettingsOpen -> when (mainUiState.selectedTab) {
                TesshTab.TERMINAL -> 64.dp
                TesshTab.VIEWER -> 68.dp
                TesshTab.HOSTS, TesshTab.CREDENTIALS -> 14.dp
            }
            else -> 14.dp
        }

        TesshToastHost(
            message = currentToast,
            onDismiss = { currentToast = null },
            bottomOffset = toastBottomOffset
        )
    }
}

@Composable
private fun TesshScreenContent(
    widthSizeClass: WindowWidthSizeClass,
    selectedTab: TesshTab,
    isSettingsOpen: Boolean,
    activeSshCount: Int,
    activeViewerCount: Int,
    isViewerFullscreen: Boolean,
    isTerminalFullscreen: Boolean,
    showSettingsBackButton: Boolean,
    onOpenSettings: () -> Unit,
    onCloseSettings: () -> Unit,
    onViewerFullscreenChanged: (Boolean) -> Unit,
    onTerminalFullscreenChanged: (Boolean) -> Unit,
    hostsViewModel: HostsViewModel
) {
    if (isSettingsOpen) {
        SettingsScreen(
            widthSizeClass = widthSizeClass,
            onBack = onCloseSettings,
            showBackButton = showSettingsBackButton
        )
    } else {
        when (selectedTab) {
            TesshTab.HOSTS -> EquiposScreen(
                widthSizeClass = widthSizeClass,
                onOpenSettings = onOpenSettings,
                viewModel = hostsViewModel
            )

            TesshTab.TERMINAL -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!isTerminalFullscreen) {
                            Modifier
                                .background(if (activeSshCount > 0) BrandSurface else BrandBg)
                                .statusBarsPadding()
                        } else {
                            Modifier.background(BrandBg)
                        }
                    )
            ) {
                TerminalScreen(
                    widthSizeClass = widthSizeClass,
                    isFullscreen = isTerminalFullscreen,
                    onFullscreenChanged = onTerminalFullscreenChanged
                )
            }

            TesshTab.VIEWER -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!isViewerFullscreen) {
                            Modifier
                                .background(if (activeViewerCount > 0) BrandSurface else BrandBg)
                                .statusBarsPadding()
                        } else {
                            Modifier
                        }
                    )
            ) {
                RemoteViewerScreen(
                    widthSizeClass = widthSizeClass,
                    onFullscreenChanged = onViewerFullscreenChanged
                )
            }

            TesshTab.CREDENTIALS -> CredentialsScreen(
                widthSizeClass = widthSizeClass,
                onOpenSettings = onOpenSettings
            )
        }
    }
}

@Composable
private fun TesshBottomNavBar(
    selectedTab: TesshTab,
    activeSshCount: Int,
    activeViewerCount: Int,
    onSelectTab: (TesshTab) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BrandSurface,
        contentColor = BrandCream
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 1.dp, color = BrandBorder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .heightIn(min = 66.dp)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrimaryDestinations.forEach { destination ->
                    val selected = selectedTab == destination.tab
                    val badgeCount = when (destination.tab) {
                        TesshTab.TERMINAL -> activeSshCount
                        TesshTab.VIEWER -> activeViewerCount
                        else -> 0
                    }
                    BottomNavItem(
                        destination = destination,
                        selected = selected,
                        badgeCount = badgeCount,
                        onClick = { onSelectTab(destination.tab) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    destination: NavDestination,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor = if (selected) BrandPrimary else BrandMuted
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(30.dp)
                .clip(CircleShape)
                .background(if (selected) BrandCrimsonBg else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = destination.icon,
                contentDescription = destination.label,
                modifier = Modifier.size(20.dp),
                tint = contentColor
            )
            if (badgeCount > 0) {
                SessionCountBadge(
                    count = badgeCount,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-8).dp, y = 2.dp)
                )
            }
        }
        Text(
            text = destination.label,
            color = contentColor,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            lineHeight = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TesshNavigationRail(
    selectedTab: TesshTab,
    isSettingsOpen: Boolean,
    activeSshCount: Int,
    activeViewerCount: Int,
    onAddHostClick: () -> Unit,
    onSelectTab: (TesshTab) -> Unit,
    onSettingsClick: () -> Unit
) {
    Row(modifier = Modifier.fillMaxHeight()) {
        Surface(
            modifier = Modifier.fillMaxHeight(),
            color = BrandSurface,
            contentColor = BrandCream
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .width(84.dp)
            ) {
                val isCompactHeight = maxHeight < 480.dp
                val verticalPadding = if (isCompactHeight) 6.dp else 14.dp
                val logoSize = if (isCompactHeight) 34.dp else 48.dp
                val logoRadius = if (isCompactHeight) 10.dp else 16.dp
                val fabSize = if (isCompactHeight) 34.dp else 48.dp
                val fabRadius = if (isCompactHeight) 10.dp else 16.dp
                val fabIconSize = if (isCompactHeight) 18.dp else 24.dp
                val topGap = if (isCompactHeight) 6.dp else 14.dp
                val midGap = if (isCompactHeight) 8.dp else 20.dp
                val itemGap = if (isCompactHeight) 4.dp else 10.dp
                val bottomGap = if (isCompactHeight) 4.dp else 8.dp

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = verticalPadding, horizontal = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Top TESSH logo tile
                    TesshLogoTile(
                        size = logoSize,
                        cornerRadius = logoRadius
                    )

                    Spacer(modifier = Modifier.height(topGap))

                    // Square-rounded '+' FAB to add host
                    Surface(
                        onClick = onAddHostClick,
                        modifier = Modifier.size(fabSize),
                        shape = RoundedCornerShape(fabRadius),
                        color = BrandPrimary,
                        contentColor = BrandCream,
                        border = BorderStroke(1.dp, BrandPrimary)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Agregar Equipo",
                                modifier = Modifier.size(fabIconSize),
                                tint = BrandCream
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(midGap))

                    // Center 4 primary tabs inside a scrollable weighted region so bottom Ajustes is never clipped
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(itemGap),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PrimaryDestinations.forEach { destination ->
                            val selected = !isSettingsOpen && selectedTab == destination.tab
                            val badgeCount = when (destination.tab) {
                                TesshTab.TERMINAL -> activeSshCount
                                TesshTab.VIEWER -> activeViewerCount
                                else -> 0
                            }
                            RailNavItem(
                                icon = destination.icon,
                                label = destination.label,
                                selected = selected,
                                badgeCount = badgeCount,
                                compact = isCompactHeight,
                                onClick = { onSelectTab(destination.tab) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(bottomGap))

                    // Bottom anchored Ajustes item (always pinned in the bottom-left corner)
                    RailNavItem(
                        icon = Icons.Rounded.Settings,
                        label = "Ajustes",
                        selected = isSettingsOpen,
                        badgeCount = 0,
                        compact = isCompactHeight,
                        onClick = onSettingsClick
                    )
                }
            }
        }

        VerticalDivider(thickness = 1.dp, color = BrandBorder)
    }
}

@Composable
private fun RailNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    compact: Boolean = false
) {
    val contentColor = if (selected) BrandPrimary else BrandMuted
    val interactionSource = remember { MutableInteractionSource() }
    val minHeight = if (compact) 36.dp else 52.dp
    val pillWidth = if (compact) 46.dp else 56.dp
    val pillHeight = if (compact) 22.dp else 32.dp
    val iconSize = if (compact) 17.dp else 20.dp
    val verticalPadding = if (compact) 2.dp else 4.dp
    val labelSpacing = if (compact) 2.dp else 4.dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = minHeight)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(vertical = verticalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(labelSpacing, Alignment.CenterVertically)
    ) {
        Box(
            modifier = Modifier
                .width(pillWidth)
                .height(pillHeight)
                .clip(CircleShape)
                .background(if (selected) BrandCrimsonBg else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(iconSize),
                tint = contentColor
            )
            if (badgeCount > 0) {
                SessionCountBadge(
                    count = badgeCount,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = if (compact) (-4).dp else (-7).dp, y = if (compact) 0.dp else 2.dp)
                )
            }
        }
        Text(
            text = label,
            color = contentColor,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = if (compact) 9.sp else 10.sp,
            lineHeight = if (compact) 11.sp else 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SessionCountBadge(
    count: Int,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
            .clip(CircleShape)
            .background(BrandPrimary)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 9) "9+" else count.toString(),
            color = BrandCream,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 9.sp,
            lineHeight = 10.sp
        )
    }
}

@Composable
private fun KeepScreenOnEffect(keepScreenOn: Boolean) {
    val context = LocalContext.current
    DisposableEffect(context, keepScreenOn) {
        val window = context.findFragmentActivity()?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

@Composable
private fun ImmersiveFullscreenEffect(
    isFullscreen: Boolean,
    lockLandscape: Boolean
) {
    val context = LocalContext.current
    val view = LocalView.current

    DisposableEffect(context, view, isFullscreen, lockLandscape) {
        val activity = context.findFragmentActivity()
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousOrientation = activity?.requestedOrientation
            ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        if (isFullscreen && activity != null && controller != null) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            if (lockLandscape) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }

        onDispose {
            if (isFullscreen && activity != null && controller != null) {
                controller.show(WindowInsetsCompat.Type.systemBars())
                if (lockLandscape) {
                    activity.requestedOrientation = previousOrientation
                }
            }
        }
    }
}
