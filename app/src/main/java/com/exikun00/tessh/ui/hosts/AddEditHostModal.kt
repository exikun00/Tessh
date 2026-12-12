package com.exikun00.tessh.ui.hosts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.model.AlternativeAddress
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshConfirmDialog
import com.exikun00.tessh.ui.components.TesshModalSheetOrDialog
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPasswordField
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.components.TesshTextField
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandDim
import com.exikun00.tessh.ui.theme.BrandElevated
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily
import java.util.UUID

private class EditableAltAddress(
    val id: String = UUID.randomUUID().toString(),
    label: String = "",
    ip: String = "",
    viewerUri: String = ""
) {
    var label by mutableStateOf(label)
    var ip by mutableStateOf(ip)
    var viewerUri by mutableStateOf(viewerUri)
}

@Composable
internal fun AddEditHostModal(
    editingHost: HostConfig?,
    availableSshKeys: List<SshKeyRecord>,
    isCompact: Boolean,
    onDismiss: () -> Unit,
    onSave: (HostConfig, CharArray?) -> Unit,
    onDelete: (String) -> Unit
) {
    val isEditing = editingHost != null

    var name by remember(editingHost) { mutableStateOf(editingHost?.name.orEmpty()) }
    var primaryIp by remember(editingHost) { mutableStateOf(editingHost?.primaryIp.orEmpty()) }
    var sshUser by remember(editingHost) { mutableStateOf(editingHost?.sshUser ?: "root") }
    var sshPortText by remember(editingHost) { mutableStateOf((editingHost?.sshPort ?: 22).toString()) }
    var osLabel by remember(editingHost) { mutableStateOf(editingHost?.osLabel.orEmpty()) }
    var hostType by remember(editingHost) {
        mutableStateOf(editingHost?.hostType ?: HostType.QEMU_KVM)
    }
    var parentHostOrMac by remember(editingHost) {
        mutableStateOf(editingHost?.parentHostOrMac.orEmpty())
    }
    var authType by remember(editingHost) {
        mutableStateOf(editingHost?.authType ?: AuthType.PROMPT)
    }
    var selectedKeyId by remember(editingHost, availableSshKeys) {
        mutableStateOf(editingHost?.authKeyId ?: availableSshKeys.firstOrNull()?.id)
    }
    var password by remember(editingHost) { mutableStateOf("") }
    var primaryViewerUri by remember(editingHost) {
        mutableStateOf(editingHost?.primaryViewerUri.orEmpty())
    }

    val altAddresses = remember(editingHost) {
        mutableStateListOf<EditableAltAddress>().apply {
            editingHost?.alternativeAddresses?.forEach { alt ->
                add(
                    EditableAltAddress(
                        id = alt.id,
                        label = alt.label,
                        ip = alt.ip,
                        viewerUri = alt.viewerUri
                    )
                )
            }
        }
    }

    var nameError by remember { mutableStateOf<String?>(null) }
    var ipError by remember { mutableStateOf<String?>(null) }
    var portError by remember { mutableStateOf<String?>(null) }
    var authError by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    fun attemptSave() {
        val trimmedName = name.trim()
        val trimmedIp = primaryIp.trim()
        val parsedPort = sshPortText.trim().toIntOrNull()

        nameError = if (trimmedName.isEmpty()) "Ingresa un nombre para el equipo" else null
        ipError = if (trimmedIp.isEmpty()) "Ingresa una IP o hostname" else null
        portError = if (parsedPort == null || parsedPort !in 1..65535) "Puerto inválido (1-65535)" else null
        authError = when {
            authType == AuthType.KEY && selectedKeyId.isNullOrBlank() ->
                "Selecciona una llave SSH o cambia el método"
            authType == AuthType.PASSWORD && !isEditing && password.isEmpty() ->
                "Ingresa una contraseña para guardar"
            else -> null
        }

        if (nameError != null || ipError != null || portError != null || authError != null) {
            return
        }

        val cleanedAltAddresses = altAddresses
            .filter { it.ip.trim().isNotEmpty() }
            .mapIndexed { idx, row ->
                AlternativeAddress(
                    id = row.id,
                    label = row.label.trim().ifEmpty { "Ruta ${idx + 1}" },
                    ip = row.ip.trim(),
                    viewerUri = row.viewerUri.trim()
                )
            }

        val existingIndex = editingHost?.activeAddressIndex ?: -1
        val safeActiveIndex = if (existingIndex in cleanedAltAddresses.indices) existingIndex else -1

        val config = HostConfig(
            id = editingHost?.id.orEmpty(),
            name = trimmedName,
            primaryIp = trimmedIp,
            sshPort = parsedPort ?: 22,
            sshUser = sshUser.trim().ifEmpty { "root" },
            osLabel = osLabel.trim(),
            hostType = hostType,
            parentHostOrMac = parentHostOrMac.trim(),
            authType = authType,
            authKeyId = if (authType == AuthType.KEY) selectedKeyId else null,
            primaryViewerUri = primaryViewerUri.trim(),
            alternativeAddresses = cleanedAltAddresses,
            activeAddressIndex = safeActiveIndex
        )

        val passwordChars = if (authType == AuthType.PASSWORD && password.isNotEmpty()) {
            password.toCharArray()
        } else {
            null
        }
        password = ""
        onSave(config, passwordChars)
    }

    TesshModalSheetOrDialog(
        title = if (isEditing) "Editar Equipo" else "Agregar Equipo",
        subtitle = if (isEditing) "Actualiza la configuración de conexión y rutas" else "Registra un servidor físico, VM o contenedor",
        onDismissRequest = onDismiss,
        maxWidth = 576.dp,
        footer = {
            if (isEditing && editingHost != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TesshNeutralButton(
                        text = "Eliminar",
                        onClick = { showDeleteConfirm = true },
                        leadingIcon = Icons.Rounded.DeleteOutline,
                        pillShape = true
                    )
                    TesshPrimaryButton(
                        text = "Guardar Cambios",
                        onClick = ::attemptSave,
                        modifier = Modifier.weight(1f),
                        pillShape = true
                    )
                }
            } else {
                TesshPrimaryButton(
                    text = "Guardar Equipo",
                    onClick = ::attemptSave,
                    modifier = Modifier.fillMaxWidth(),
                    pillShape = true
                )
            }
        }
    ) {
        // Basic Identification Fields
        TesshTextField(
            value = name,
            onValueChange = {
                name = it
                nameError = null
            },
            label = "Nombre del equipo",
            placeholder = "Ej: Proxmox Node 01",
            isError = nameError != null,
            supportingText = nameError
        )

        TesshTextField(
            value = primaryIp,
            onValueChange = {
                primaryIp = it
                ipError = null
            },
            label = "IP / Host principal",
            placeholder = "Ej: 192.168.1.50",
            monospace = true,
            isError = ipError != null,
            supportingText = ipError
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TesshTextField(
                value = sshUser,
                onValueChange = { sshUser = it },
                modifier = Modifier.weight(1.4f),
                label = "Usuario SSH",
                placeholder = "root",
                monospace = true
            )
            TesshTextField(
                value = sshPortText,
                onValueChange = { value ->
                    sshPortText = value.filter { it.isDigit() }.take(5)
                    portError = null
                },
                modifier = Modifier.weight(1f),
                label = "Puerto SSH",
                placeholder = "22",
                monospace = true,
                isError = portError != null,
                supportingText = portError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }

        TesshTextField(
            value = osLabel,
            onValueChange = { osLabel = it },
            label = "Sistema Operativo (Opcional)",
            placeholder = "Ej: Debian 12 / Ubuntu 24.04"
        )

        // Grouped Host Type Selector
        HostTypeGroupedSelector(
            selectedType = hostType,
            onSelectType = { hostType = it }
        )

        // Dynamic Contextual Field: MAC WoL vs Parent Hypervisor Node
        TesshTextField(
            value = parentHostOrMac,
            onValueChange = { parentHostOrMac = it },
            label = if (hostType.isPhysical) {
                "MAC Wake-on-LAN (Opcional)"
            } else {
                "Nodo Padre (Hipervisor)"
            },
            placeholder = if (hostType.isPhysical) {
                "AA:BB:CC:DD:EE:FF"
            } else {
                "Ej: pve-node-01"
            },
            monospace = hostType.isPhysical
        )

        // Auth Method Selector
        AuthMethodSelector(
            selectedAuthType = authType,
            onSelectAuthType = {
                authType = it
                authError = null
                if (it == AuthType.KEY && selectedKeyId == null) {
                    selectedKeyId = availableSshKeys.firstOrNull()?.id
                }
            }
        )

        if (authType == AuthType.KEY) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Llave SSH asociada",
                    color = if (authError != null) BrandPrimary else BrandMuted,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp
                )
                if (availableSshKeys.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = BrandBg,
                        border = BorderStroke(1.dp, if (authError != null) BrandPrimary else BrandBorder)
                    ) {
                        Text(
                            text = "No hay llaves SSH guardadas. Genera una en la pestaña Credenciales.",
                            modifier = Modifier.padding(12.dp),
                            color = BrandMuted,
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableSshKeys.forEach { key ->
                            val isSelected = selectedKeyId == key.id
                            Surface(
                                onClick = {
                                    selectedKeyId = key.id
                                    authError = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) BrandCrimsonBg else BrandBg,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) BrandPrimary else BrandBorder
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = key.name,
                                        modifier = Modifier.weight(1f),
                                        color = BrandCream,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    TesshBadge(
                                        text = key.algorithm.label,
                                        highlighted = isSelected
                                    )
                                }
                            }
                        }
                    }
                }
                if (authError != null) {
                    Text(
                        text = authError.orEmpty(),
                        color = BrandPrimary,
                        fontFamily = InterFontFamily,
                        fontSize = 11.sp
                    )
                }
            }
        } else if (authType == AuthType.PASSWORD) {
            TesshPasswordField(
                value = password,
                onValueChange = {
                    password = it
                    authError = null
                },
                label = "Contraseña SSH",
                placeholder = if (isEditing) "Dejar vacío para mantener la guardada" else "Ingresa la contraseña",
                isError = authError != null,
                supportingText = authError
            )
        }

        // Primary Remote Viewer URI
        TesshTextField(
            value = primaryViewerUri,
            onValueChange = { primaryViewerUri = it },
            label = "URI Remote Viewer Principal (Opcional)",
            placeholder = "spice://192.168.1.50:5900 o vnc://192.168.1.50:5901",
            monospace = true
        )

        // Dynamic Alternative Addresses Section
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Direcciones Alternativas",
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "Rutas rápidas (Tailscale, WireGuard, WAN)",
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontSize = 11.sp
                    )
                }
                Surface(
                    onClick = { altAddresses.add(EditableAltAddress()) },
                    shape = RoundedCornerShape(10.dp),
                    color = BrandCrimsonBg,
                    border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.50f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = BrandPrimary
                        )
                        Text(
                            text = "Agregar",
                            color = BrandCream,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            if (altAddresses.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = BrandBg,
                    border = BorderStroke(1.dp, BrandBorder)
                ) {
                    Text(
                        text = "Sin direcciones alternativas configuradas.",
                        modifier = Modifier.padding(12.dp),
                        color = BrandDim,
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp
                    )
                }
            } else {
                altAddresses.forEachIndexed { index, row ->
                    AlternativeAddressEditorRow(
                        row = row,
                        index = index,
                        isCompact = isCompact,
                        onRemove = { altAddresses.removeAt(index) }
                    )
                }
            }
        }
    }

    if (showDeleteConfirm && editingHost != null) {
        TesshConfirmDialog(
            title = "Eliminar Equipo",
            message = "¿Deseas eliminar '${editingHost.name}' y sus credenciales asociadas? Esta acción no se puede deshacer.",
            confirmText = "Eliminar",
            onConfirm = {
                showDeleteConfirm = false
                onDelete(editingHost.id)
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }
}

@Composable
private fun HostTypeGroupedSelector(
    selectedType: HostType,
    onSelectType: (HostType) -> Unit
) {
    val physicalTypes = remember { HostType.entries.filter { it.isPhysical } }
    val virtualTypes = remember { HostType.entries.filter { !it.isPhysical } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Tipo de equipo",
            color = BrandMuted,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp
        )

        Text(
            text = "EQUIPOS FÍSICOS",
            color = BrandDim,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            letterSpacing = 0.6.sp
        )
        HostTypeOptionGrid(
            types = physicalTypes,
            selectedType = selectedType,
            onSelectType = onSelectType
        )

        Text(
            text = "VIRTUALIZACIÓN",
            color = BrandDim,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            letterSpacing = 0.6.sp
        )
        HostTypeOptionGrid(
            types = virtualTypes,
            selectedType = selectedType,
            onSelectType = onSelectType
        )
    }
}

@Composable
private fun HostTypeOptionGrid(
    types: List<HostType>,
    selectedType: HostType,
    onSelectType: (HostType) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        types.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { type ->
                    val isSelected = selectedType == type
                    Surface(
                        onClick = { onSelectType(type) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) BrandCrimsonBg else BrandBg,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) BrandPrimary else BrandBorder
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = type.label,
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
                if (pair.size == 1) {
                    Box(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AuthMethodSelector(
    selectedAuthType: AuthType,
    onSelectAuthType: (AuthType) -> Unit
) {
    val options = remember {
        listOf(
            AuthType.PROMPT to "Pedir contraseña",
            AuthType.KEY to "Usar Llave SSH",
            AuthType.PASSWORD to "Guardar contraseña"
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Método de autenticación",
            color = BrandMuted,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { (type, label) ->
                val isSelected = selectedAuthType == type
                Surface(
                    onClick = { onSelectAuthType(type) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) BrandCrimsonBg else BrandBg,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) BrandPrimary else BrandBorder
                    )
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) BrandCream else BrandMuted,
                            fontFamily = InterFontFamily,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlternativeAddressEditorRow(
    row: EditableAltAddress,
    index: Int,
    isCompact: Boolean,
    onRemove: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = BrandBg,
        border = BorderStroke(1.dp, BrandBorder)
    ) {
        if (isCompact) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TesshTextField(
                        value = row.label,
                        onValueChange = { row.label = it },
                        modifier = Modifier.weight(1f),
                        placeholder = "Etiqueta (Ej: Tailscale)"
                    )
                    Surface(
                        onClick = onRemove,
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = BrandElevated,
                        border = BorderStroke(1.dp, BrandBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Quitar ruta ${index + 1}",
                                modifier = Modifier.size(16.dp),
                                tint = BrandMuted
                            )
                        }
                    }
                }
                TesshTextField(
                    value = row.ip,
                    onValueChange = { row.ip = it },
                    placeholder = "IP / Host alternativo",
                    monospace = true
                )
                TesshTextField(
                    value = row.viewerUri,
                    onValueChange = { row.viewerUri = it },
                    placeholder = "URI Remote Viewer (Opcional)",
                    monospace = true
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(PaddingValues(10.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TesshTextField(
                    value = row.label,
                    onValueChange = { row.label = it },
                    modifier = Modifier.weight(0.9f),
                    placeholder = "Etiqueta"
                )
                TesshTextField(
                    value = row.ip,
                    onValueChange = { row.ip = it },
                    modifier = Modifier.weight(1.1f),
                    placeholder = "IP / Host",
                    monospace = true
                )
                TesshTextField(
                    value = row.viewerUri,
                    onValueChange = { row.viewerUri = it },
                    modifier = Modifier.weight(1.3f),
                    placeholder = "URI Viewer",
                    monospace = true
                )
                Surface(
                    onClick = onRemove,
                    modifier = Modifier.size(42.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = BrandElevated,
                    border = BorderStroke(1.dp, BrandBorder)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Quitar ruta ${index + 1}",
                            modifier = Modifier.size(16.dp),
                            tint = BrandMuted
                        )
                    }
                }
            }
        }
    }
}
