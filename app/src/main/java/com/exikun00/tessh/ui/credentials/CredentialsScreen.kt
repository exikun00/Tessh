package com.exikun00.tessh.ui.credentials

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.presentation.CredentialsSubTab
import com.exikun00.tessh.presentation.CredentialsUiEvent
import com.exikun00.tessh.presentation.CredentialsViewModel
import com.exikun00.tessh.presentation.HostCredentialItem
import com.exikun00.tessh.ui.components.BiometricHelper
import com.exikun00.tessh.ui.components.BiometricResult
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshCard
import com.exikun00.tessh.ui.components.TesshConfirmDialog
import com.exikun00.tessh.ui.components.TesshEmptyState
import com.exikun00.tessh.ui.components.TesshIconSquareButton
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.components.TesshToastHost
import com.exikun00.tessh.ui.components.findFragmentActivity
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandElevated
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.BrandSurface
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily
import com.exikun00.tessh.ui.theme.TesshMonoStyles

@Composable
fun CredentialsScreen(
    widthSizeClass: WindowWidthSizeClass,
    onOpenSettings: () -> Unit,
    viewModel: CredentialsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact

    var keyPendingDelete by remember { mutableStateOf<SshKeyRecord?>(null) }
    var biometricFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(viewModel, context) {
        viewModel.events.collect { event ->
            when (event) {
                is CredentialsUiEvent.CopyToClipboard -> {
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText(event.label, event.text))
                }

                is CredentialsUiEvent.ShowToast -> {
                    // Handled globally via AppSessionCoordinator -> MainViewModel toast host.
                }
            }
        }
    }

    fun executeProtectedAction(
        title: String,
        subtitle: String,
        onAuthorized: () -> Unit
    ) {
        if (!uiState.requireBiometric) {
            onAuthorized()
            return
        }
        val activity = context.findFragmentActivity()
        if (activity == null) {
            biometricFeedback = "No se pudo verificar la identidad en esta pantalla"
            return
        }
        BiometricHelper.authenticate(
            activity = activity,
            title = title,
            subtitle = subtitle
        ) { result ->
            when (result) {
                BiometricResult.Success -> onAuthorized()
                BiometricResult.Cancelled -> Unit
                is BiometricResult.Error -> {
                    biometricFeedback = result.message
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (isCompact) {
                PhoneCredentialsHeader(
                    selectedSubTab = uiState.selectedSubTab,
                    onSelectSubTab = viewModel::selectSubTab,
                    onGenerateKey = viewModel::openGenerateKeyModal,
                    onOpenSettings = onOpenSettings
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (uiState.selectedSubTab) {
                        CredentialsSubTab.PASSWORDS -> {
                            HostCredentialsList(
                                items = uiState.hostCredentials,
                                contentPadding = PaddingValues(16.dp),
                                onEdit = { item ->
                                    executeProtectedAction(
                                        title = "Editar credencial",
                                        subtitle = "Confirma tu identidad para modificar '${item.host.name}'"
                                    ) {
                                        viewModel.openEditCredential(item)
                                    }
                                }
                            )
                        }

                        CredentialsSubTab.SSH_KEYS -> {
                            SshKeysList(
                                keys = uiState.sshKeys,
                                contentPadding = PaddingValues(16.dp),
                                onCopy = { key ->
                                    executeProtectedAction(
                                        title = "Copiar llave pública",
                                        subtitle = "Confirma tu identidad para copiar '${key.name}'"
                                    ) {
                                        viewModel.copyPublicKey(key)
                                    }
                                },
                                onDeleteRequest = { key ->
                                    executeProtectedAction(
                                        title = "Eliminar llave SSH",
                                        subtitle = "Confirma tu identidad para eliminar '${key.name}'"
                                    ) {
                                        keyPendingDelete = key
                                    }
                                },
                                onGenerateKey = viewModel::openGenerateKeyModal
                            )
                        }
                    }
                }
            } else {
                TabletCredentialsHeader(
                    onGenerateKey = viewModel::openGenerateKeyModal
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    // Left Column: Host Passwords & Access
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SectionColumnHeader(
                            title = "CONTRASEÑAS Y ACCESO POR EQUIPO",
                            count = uiState.hostCredentials.size
                        )
                        HostCredentialsList(
                            items = uiState.hostCredentials,
                            contentPadding = PaddingValues(bottom = 16.dp),
                            onEdit = { item ->
                                executeProtectedAction(
                                    title = "Editar credencial",
                                    subtitle = "Confirma tu identidad para modificar '${item.host.name}'"
                                ) {
                                    viewModel.openEditCredential(item)
                                }
                            }
                        )
                    }

                    // Right Column: Saved SSH Keys
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SectionColumnHeader(
                            title = "LLAVES SSH GUARDADAS",
                            count = uiState.sshKeys.size
                        )
                        SshKeysList(
                            keys = uiState.sshKeys,
                            contentPadding = PaddingValues(bottom = 16.dp),
                            onCopy = { key ->
                                executeProtectedAction(
                                    title = "Copiar llave pública",
                                    subtitle = "Confirma tu identidad para copiar '${key.name}'"
                                ) {
                                    viewModel.copyPublicKey(key)
                                }
                            },
                            onDeleteRequest = { key ->
                                executeProtectedAction(
                                    title = "Eliminar llave SSH",
                                    subtitle = "Confirma tu identidad para eliminar '${key.name}'"
                                ) {
                                    keyPendingDelete = key
                                }
                            },
                            onGenerateKey = viewModel::openGenerateKeyModal
                        )
                    }
                }
            }
        }

        TesshToastHost(
            message = biometricFeedback,
            onDismiss = { biometricFeedback = null },
            bottomOffset = if (isCompact) 8.dp else 12.dp
        )
    }

    // Edit Host Credential Modal
    val editingCredential = uiState.editingHostCredential
    if (editingCredential != null) {
        EditCredentialModal(
            item = editingCredential,
            availableKeys = uiState.sshKeys,
            onDismiss = viewModel::dismissEditCredential,
            onSave = { authType, keyId, password ->
                viewModel.saveHostCredential(
                    hostId = editingCredential.host.id,
                    authType = authType,
                    authKeyId = keyId,
                    password = password
                )
            }
        )
    }

    // Generate SSH Key Modal
    if (uiState.isGenerateKeyModalOpen) {
        GenerateSshKeyModal(
            isGenerating = uiState.isGeneratingKey,
            onDismiss = viewModel::dismissGenerateKeyModal,
            onGenerate = viewModel::generateSshKey
        )
    }

    // Confirm Delete SSH Key Dialog
    val deletingKey = keyPendingDelete
    if (deletingKey != null) {
        TesshConfirmDialog(
            title = "Eliminar Llave SSH",
            message = "¿Deseas eliminar la llave '${deletingKey.name}'? Los equipos que la usen deberán cambiar de método de acceso.",
            confirmText = "Eliminar",
            onConfirm = {
                val id = deletingKey.id
                keyPendingDelete = null
                viewModel.deleteSshKey(id)
            },
            onDismiss = { keyPendingDelete = null }
        )
    }
}

@Composable
private fun PhoneCredentialsHeader(
    selectedSubTab: CredentialsSubTab,
    onSelectSubTab: (CredentialsSubTab) -> Unit,
    onGenerateKey: () -> Unit,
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
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Credenciales",
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        lineHeight = 20.sp
                    )
                    Text(
                        text = "Contraseñas y llaves SSH cifradas",
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        lineHeight = 14.sp
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (selectedSubTab == CredentialsSubTab.SSH_KEYS) {
                        TesshPrimaryButton(
                            text = "Generar Llave",
                            onClick = onGenerateKey,
                            pillShape = true,
                            leadingIcon = Icons.Rounded.Add,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                    TesshIconSquareButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = "Configuración",
                        onClick = onOpenSettings,
                        size = 42.dp,
                        cornerRadius = 12.dp
                    )
                }
            }

            // 2-Segment Sub-Tab Selector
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
                    CredentialsSegmentTab(
                        label = "Contraseñas",
                        selected = selectedSubTab == CredentialsSubTab.PASSWORDS,
                        onClick = { onSelectSubTab(CredentialsSubTab.PASSWORDS) },
                        modifier = Modifier.weight(1f)
                    )
                    CredentialsSegmentTab(
                        label = "Llaves SSH",
                        selected = selectedSubTab == CredentialsSubTab.SSH_KEYS,
                        onClick = { onSelectSubTab(CredentialsSubTab.SSH_KEYS) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = BrandBorder)
    }
}

@Composable
private fun CredentialsSegmentTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        color = if (selected) BrandElevated else BrandBg,
        border = if (selected) BorderStroke(1.dp, BrandBorder) else null
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) BrandCream else BrandMuted,
                fontFamily = InterFontFamily,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TabletCredentialsHeader(
    onGenerateKey: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BrandSurface)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Credenciales",
                    color = BrandCream,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                    lineHeight = 22.sp
                )
                Text(
                    text = "Contraseñas por equipo y llaves SSH guardadas en bóveda cifrada",
                    color = BrandMuted,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp
                )
            }

            TesshPrimaryButton(
                text = "Generar Llave SSH",
                onClick = onGenerateKey,
                pillShape = true,
                leadingIcon = Icons.Rounded.Add
            )
        }
        HorizontalDivider(thickness = 1.dp, color = BrandBorder)
    }
}

@Composable
private fun SectionColumnHeader(
    title: String,
    count: Int
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            color = BrandMuted,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            letterSpacing = 0.7.sp
        )
        TesshBadge(
            text = count.toString(),
            highlighted = false,
            monospace = true
        )
    }
}

@Composable
private fun HostCredentialsList(
    items: List<HostCredentialItem>,
    contentPadding: PaddingValues,
    onEdit: (HostCredentialItem) -> Unit
) {
    if (items.isEmpty()) {
        TesshEmptyState(
            icon = Icons.Rounded.Lock,
            title = "Sin equipos registrados",
            subtitle = "Agrega equipos en la pestaña Equipos para gestionar sus contraseñas y llaves."
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(items = items, key = { it.host.id }) { item ->
            HostCredentialCard(
                item = item,
                onEdit = { onEdit(item) }
            )
        }
    }
}

@Composable
private fun HostCredentialCard(
    item: HostCredentialItem,
    onEdit: () -> Unit
) {
    val authIcon = when (item.host.authType) {
        AuthType.KEY -> Icons.Rounded.Key
        AuthType.PASSWORD -> Icons.Rounded.Lock
        AuthType.PROMPT -> Icons.Rounded.LockOpen
    }
    val authIconTint = when (item.host.authType) {
        AuthType.KEY, AuthType.PASSWORD -> BrandPrimary
        AuthType.PROMPT -> BrandMuted
    }

    TesshCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = item.host.name,
                        modifier = Modifier.weight(1f, fill = false),
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TesshBadge(
                        text = item.host.hostType.label,
                        highlighted = false,
                        monospace = false
                    )
                }

                Text(
                    text = "${item.host.sshUser}@${item.resolvedEndpoint.ip}",
                    color = BrandMuted,
                    style = TesshMonoStyles.address,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = authIcon,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = authIconTint
                    )
                    Text(
                        text = item.authSummary,
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            TesshNeutralButton(
                text = "Editar",
                onClick = onEdit,
                pillShape = false,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun SshKeysList(
    keys: List<SshKeyRecord>,
    contentPadding: PaddingValues,
    onCopy: (SshKeyRecord) -> Unit,
    onDeleteRequest: (SshKeyRecord) -> Unit,
    onGenerateKey: () -> Unit
) {
    if (keys.isEmpty()) {
        TesshEmptyState(
            icon = Icons.Rounded.VpnKey,
            title = "Sin llaves SSH guardadas",
            subtitle = "Genera pares de claves Ed25519, RSA 4096 o ECDSA para autenticarte sin contraseña.",
            primaryActionLabel = "Generar Llave",
            onPrimaryAction = onGenerateKey
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(items = keys, key = { it.id }) { key ->
            SshKeyCard(
                key = key,
                onCopy = { onCopy(key) },
                onDelete = { onDeleteRequest(key) }
            )
        }
    }
}

@Composable
private fun SshKeyCard(
    key: SshKeyRecord,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    TesshCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = key.name,
                        modifier = Modifier.weight(1f, fill = false),
                        color = BrandCream,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TesshBadge(
                        text = key.algorithm.label,
                        highlighted = true,
                        monospace = true
                    )
                }

                Text(
                    text = key.fingerprintSha256,
                    color = BrandMuted,
                    style = TesshMonoStyles.fingerprint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TesshNeutralButton(
                    text = "Copiar",
                    onClick = onCopy,
                    pillShape = false,
                    leadingIcon = Icons.Rounded.ContentCopy,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                )
                TesshIconSquareButton(
                    icon = Icons.Rounded.DeleteOutline,
                    contentDescription = "Eliminar llave ${key.name}",
                    onClick = onDelete,
                    size = 42.dp,
                    cornerRadius = 12.dp,
                    tint = BrandMuted
                )
            }
        }
    }
}
