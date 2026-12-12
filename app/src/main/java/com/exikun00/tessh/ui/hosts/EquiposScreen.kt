package com.exikun00.tessh.ui.hosts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.exikun00.tessh.presentation.HostFilter
import com.exikun00.tessh.presentation.HostsViewModel
import com.exikun00.tessh.ui.components.TesshEmptyState
import com.exikun00.tessh.ui.components.TesshFilterChip
import com.exikun00.tessh.ui.components.TesshIconSquareButton
import com.exikun00.tessh.ui.components.TesshLogo
import com.exikun00.tessh.ui.components.TesshLogoWordmark
import com.exikun00.tessh.ui.components.TesshTextField
import com.exikun00.tessh.ui.theme.BrandAccent
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandElevated
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.BrandSurface
import com.exikun00.tessh.ui.theme.InterFontFamily

@Composable
fun EquiposScreen(
    widthSizeClass: WindowWidthSizeClass,
    onOpenSettings: () -> Unit,
    viewModel: HostsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact
    val isExpanded = widthSizeClass == WindowWidthSizeClass.Expanded

    val lifecycleOwner = LocalLifecycleOwner.current

    // Collect ViewModel events cleanly (toast messages are bridged globally via AppSessionCoordinator).
    LaunchedEffect(viewModel) {
        viewModel.events.collect { /* Handled globally via coordinator toast channel */ }
    }

    // Periodically refresh host reachability + CPU/RAM telemetry while Equipos is visible and started.
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.runPeriodicPolling()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandBg)
    ) {
        if (isCompact) {
            PhoneEquiposHeader(
                searchQuery = uiState.searchQuery,
                selectedFilter = uiState.selectedFilter,
                isRefreshing = uiState.isRefreshing,
                onSearchChange = viewModel::onSearchQueryChange,
                onFilterSelected = viewModel::onFilterSelected,
                onRefresh = viewModel::refreshStatuses,
                onOpenSettings = onOpenSettings
            )
        } else {
            TabletEquiposHeader(
                isExpanded = isExpanded,
                searchQuery = uiState.searchQuery,
                selectedFilter = uiState.selectedFilter,
                isRefreshing = uiState.isRefreshing,
                onSearchChange = viewModel::onSearchQueryChange,
                onFilterSelected = viewModel::onFilterSelected,
                onRefresh = viewModel::refreshStatuses
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when {
                uiState.allHosts.isEmpty() -> {
                    TesshEmptyState(
                        icon = Icons.Rounded.Dns,
                        title = "Sin equipos configurados",
                        subtitle = "Agrega servidores físicos, máquinas virtuales o contenedores LXC para conectarte por SSH o Remote Viewer.",
                        primaryActionLabel = "Agregar Equipo",
                        onPrimaryAction = viewModel::openAddHostModal
                    )
                }

                uiState.filteredHosts.isEmpty() -> {
                    TesshEmptyState(
                        icon = Icons.Rounded.SearchOff,
                        title = "Sin coincidencias",
                        subtitle = "No se encontraron equipos con el filtro o búsqueda actual.",
                        secondaryActionLabel = "Limpiar filtros",
                        onSecondaryAction = {
                            viewModel.onSearchQueryChange("")
                            viewModel.onFilterSelected(HostFilter.ALL)
                        }
                    )
                }

                isCompact -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            top = 16.dp,
                            end = 16.dp,
                            bottom = 96.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(
                            items = uiState.filteredHosts,
                            key = { it.config.id }
                        ) { hostItem ->
                            HostCard(
                                item = hostItem,
                                isCompact = true,
                                isPowering = hostItem.config.id in uiState.poweringHostIds,
                                isConnecting = hostItem.config.id in uiState.connectingHostIds,
                                onEdit = { viewModel.openEditHostModal(hostItem.config) },
                                onSelectRoute = { idx -> viewModel.selectRoute(hostItem.config.id, idx) },
                                onConnectSsh = { viewModel.connectSsh(hostItem.config.id) },
                                onConnectViewer = { viewModel.connectViewer(hostItem.config.id) },
                                onPowerOn = { viewModel.powerOnHost(hostItem.config.id) }
                            )
                        }
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 360.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(20.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(
                            items = uiState.filteredHosts,
                            key = { it.config.id }
                        ) { hostItem ->
                            HostCard(
                                item = hostItem,
                                isCompact = false,
                                isPowering = hostItem.config.id in uiState.poweringHostIds,
                                isConnecting = hostItem.config.id in uiState.connectingHostIds,
                                onEdit = { viewModel.openEditHostModal(hostItem.config) },
                                onSelectRoute = { idx -> viewModel.selectRoute(hostItem.config.id, idx) },
                                onConnectSsh = { viewModel.connectSsh(hostItem.config.id) },
                                onConnectViewer = { viewModel.connectViewer(hostItem.config.id) },
                                onPowerOn = { viewModel.powerOnHost(hostItem.config.id) }
                            )
                        }
                    }
                }
            }

            // Phone floating "+ Agregar Equipo" FAB (tablet uses NavigationRail top "+" FAB)
            if (isCompact) {
                AddHostFloatingActionButton(
                    onClick = viewModel::openAddHostModal,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 16.dp)
                )
            }
        }
    }

    if (uiState.isHostModalOpen) {
        AddEditHostModal(
            editingHost = uiState.editingHost,
            availableSshKeys = uiState.availableSshKeys,
            isCompact = isCompact,
            onDismiss = viewModel::dismissHostModal,
            onSave = viewModel::saveHost,
            onDelete = viewModel::deleteHost
        )
    }
}

@Composable
private fun PhoneEquiposHeader(
    searchQuery: String,
    selectedFilter: HostFilter,
    isRefreshing: Boolean,
    onSearchChange: (String) -> Unit,
    onFilterSelected: (HostFilter) -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BrandSurface)
            .statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RefreshStatusSquareButton(
                        isRefreshing = isRefreshing,
                        onClick = onRefresh
                    )
                    TesshIconSquareButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = "Configuración",
                        onClick = onOpenSettings,
                        size = 42.dp,
                        cornerRadius = 12.dp
                    )
                }
            }

            HostSearchField(
                value = searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth()
            )

            HostFilterChipRow(
                selectedFilter = selectedFilter,
                onFilterSelected = onFilterSelected
            )
        }

        HorizontalDivider(thickness = 1.dp, color = BrandBorder)
    }
}

@Composable
private fun TabletEquiposHeader(
    isExpanded: Boolean,
    searchQuery: String,
    selectedFilter: HostFilter,
    isRefreshing: Boolean,
    onSearchChange: (String) -> Unit,
    onFilterSelected: (HostFilter) -> Unit,
    onRefresh: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BrandSurface)
            .statusBarsPadding()
    ) {
        if (isExpanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    TesshLogoWordmark(fontSize = 18.sp)
                    Text(
                        text = "Control VM & SSH",
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp
                    )
                }

                HostSearchField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(min = 200.dp, max = 320.dp)
                )

                HostFilterChipRow(
                    selectedFilter = selectedFilter,
                    onFilterSelected = onFilterSelected
                )

                RefreshStatusSquareButton(
                    isRefreshing = isRefreshing,
                    onClick = onRefresh
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        TesshLogoWordmark(fontSize = 17.sp)
                        Text(
                            text = "Control VM & SSH",
                            color = BrandMuted,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp
                        )
                    }

                    HostSearchField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        modifier = Modifier.weight(1f)
                    )

                    RefreshStatusSquareButton(
                        isRefreshing = isRefreshing,
                        onClick = onRefresh
                    )
                }

                HostFilterChipRow(
                    selectedFilter = selectedFilter,
                    onFilterSelected = onFilterSelected
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = BrandBorder)
    }
}

@Composable
private fun HostSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    TesshTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        placeholder = "Buscar equipo, IP, Físico, KVM, LXC...",
        leadingIcon = Icons.Rounded.Search,
        trailingContent = if (value.isNotEmpty()) {
            {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Limpiar búsqueda",
                        modifier = Modifier.size(16.dp),
                        tint = BrandMuted
                    )
                }
            }
        } else {
            null
        }
    )
}

@Composable
private fun HostFilterChipRow(
    selectedFilter: HostFilter,
    onFilterSelected: (HostFilter) -> Unit
) {
    val filters = remember {
        listOf(
            HostFilter.ALL to "Todas",
            HostFilter.ONLINE to "En línea",
            HostFilter.REMOTE_VIEWER to "Remote Viewer",
            HostFilter.STOPPED to "Apagadas"
        )
    }

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(filters, key = { it.first.name }) { (filter, label) ->
            TesshFilterChip(
                label = label,
                selected = selectedFilter == filter,
                onClick = { onFilterSelected(filter) }
            )
        }
    }
}

@Composable
private fun RefreshStatusSquareButton(
    isRefreshing: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = !isRefreshing,
        modifier = Modifier.size(42.dp),
        shape = RoundedCornerShape(12.dp),
        color = BrandElevated,
        border = BorderStroke(1.dp, BrandBorder)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = BrandPrimary
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Actualizar estado de equipos",
                    modifier = Modifier.size(20.dp),
                    tint = BrandCream
                )
            }
        }
    }
}

@Composable
private fun AddHostFloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = if (isPressed) BrandAccent else BrandPrimary,
        contentColor = BrandCream,
        shadowElevation = 10.dp,
        interactionSource = interactionSource
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = BrandCream
            )
            Text(
                text = "Agregar Equipo",
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                lineHeight = 16.sp
            )
        }
    }
}
