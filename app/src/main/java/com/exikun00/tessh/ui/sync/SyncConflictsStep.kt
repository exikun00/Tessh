package com.exikun00.tessh.ui.sync

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.sync.AltAddressesMergeMode
import com.exikun00.tessh.domain.sync.CollisionAction
import com.exikun00.tessh.domain.sync.DeletionAction
import com.exikun00.tessh.domain.sync.HostFieldKey
import com.exikun00.tessh.domain.sync.NameChoiceMode
import com.exikun00.tessh.domain.sync.SnippetAction
import com.exikun00.tessh.domain.sync.SyncConflict
import com.exikun00.tessh.domain.sync.SyncHostRecord
import com.exikun00.tessh.domain.sync.SyncResolution
import com.exikun00.tessh.domain.sync.SyncSessionState
import com.exikun00.tessh.domain.sync.SyncSide
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshCard
import com.exikun00.tessh.ui.components.TesshNeutralButton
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
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SyncConflictsStep(
    state: SyncSessionState.ResolvingConflicts,
    onUpdateResolution: (SyncResolution) -> Unit,
    onQuickHostSide: (String, SyncSide) -> Unit,
    onQuickSettingsSide: (SyncSide) -> Unit,
    onProceedToConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val labelA = state.initiatorDeviceName.ifBlank { "Dispositivo A" }
    val labelB = state.responderDeviceName.ifBlank { "Dispositivo B" }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header banner explaining role (initiator vs live mirror)
        TesshCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (state.isInitiator) {
                            "Resolver conflictos (${state.conflicts.size})"
                        } else {
                            "Vista espejo en vivo (${state.conflicts.size})"
                        },
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    if (state.autoChangesCount > 0) {
                        TesshBadge(
                            text = "+${state.autoChangesCount} automáticos",
                            highlighted = true,
                            monospace = true
                        )
                    }
                }
                Text(
                    text = if (state.isInitiator) {
                        "Elige cómo resolver cada diferencia. $labelB ve tus cambios en tiempo real y ambos dispositivos deberán confirmar el plan final."
                    } else {
                        "$labelA está resolviendo los conflictos. Cuando termine, podrás revisar el resumen exacto y confirmar o cancelar antes de guardar nada."
                    },
                    color = BrandMuted,
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }

        state.conflicts.forEach { conflict ->
            val resolution = state.resolutions[conflict.conflictId]
            when (conflict) {
                is SyncConflict.HostMatchConflict -> HostMatchConflictCard(
                    conflict = conflict,
                    resolution = resolution as? SyncResolution.HostMatchResolution
                        ?: SyncResolution.HostMatchResolution(conflict.conflictId),
                    labelA = labelA,
                    labelB = labelB,
                    editable = state.isInitiator,
                    onChange = onUpdateResolution,
                    onQuickSide = { side -> onQuickHostSide(conflict.conflictId, side) }
                )

                is SyncConflict.HostNameCollisionConflict -> HostNameCollisionCard(
                    conflict = conflict,
                    resolution = resolution as? SyncResolution.HostNameCollisionResolution
                        ?: SyncResolution.HostNameCollisionResolution(conflict.conflictId),
                    labelA = labelA,
                    labelB = labelB,
                    editable = state.isInitiator,
                    onChange = onUpdateResolution
                )

                is SyncConflict.SshKeyNameConflict -> SshKeyNameConflictCard(
                    conflict = conflict,
                    resolution = resolution as? SyncResolution.SshKeyNameResolution
                        ?: SyncResolution.SshKeyNameResolution(conflict.conflictId),
                    labelA = labelA,
                    labelB = labelB,
                    editable = state.isInitiator,
                    onChange = onUpdateResolution
                )

                is SyncConflict.SshKeyNameCollisionConflict -> SshKeyCollisionCard(
                    conflict = conflict,
                    resolution = resolution as? SyncResolution.SshKeyNameCollisionResolution
                        ?: SyncResolution.SshKeyNameCollisionResolution(conflict.conflictId),
                    labelA = labelA,
                    labelB = labelB,
                    editable = state.isInitiator,
                    onChange = onUpdateResolution
                )

                is SyncConflict.SnippetConflict -> SnippetConflictCard(
                    conflict = conflict,
                    resolution = resolution as? SyncResolution.SnippetResolution
                        ?: SyncResolution.SnippetResolution(conflict.conflictId),
                    labelA = labelA,
                    labelB = labelB,
                    editable = state.isInitiator,
                    onChange = onUpdateResolution
                )

                is SyncConflict.KnownHostConflict -> KnownHostConflictCard(
                    conflict = conflict,
                    resolution = resolution as? SyncResolution.KnownHostResolution
                        ?: SyncResolution.KnownHostResolution(conflict.conflictId),
                    labelA = labelA,
                    labelB = labelB,
                    editable = state.isInitiator,
                    onChange = onUpdateResolution
                )

                is SyncConflict.DeletionConflict -> DeletionConflictCard(
                    conflict = conflict,
                    resolution = resolution as? SyncResolution.DeletionResolution
                        ?: SyncResolution.DeletionResolution(conflict.conflictId),
                    labelA = labelA,
                    labelB = labelB,
                    editable = state.isInitiator,
                    onChange = onUpdateResolution
                )

                is SyncConflict.SettingsConflict -> SettingsConflictCard(
                    conflict = conflict,
                    resolution = resolution as? SyncResolution.SettingsResolution
                        ?: SyncResolution.SettingsResolution(conflict.conflictId),
                    labelA = labelA,
                    labelB = labelB,
                    editable = state.isInitiator,
                    onChange = onUpdateResolution,
                    onQuickSide = onQuickSettingsSide
                )
            }
        }

        if (state.isInitiator) {
            TesshPrimaryButton(
                text = "Revisar resumen y confirmar en ambos",
                onClick = onProceedToConfirm,
                modifier = Modifier.fillMaxWidth(),
                pillShape = false
            )
        }
        TesshNeutralButton(
            text = "Cancelar sincronización",
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun HostMatchConflictCard(
    conflict: SyncConflict.HostMatchConflict,
    resolution: SyncResolution.HostMatchResolution,
    labelA: String,
    labelB: String,
    editable: Boolean,
    onChange: (SyncResolution.HostMatchResolution) -> Unit,
    onQuickSide: (SyncSide) -> Unit
) {
    val hA = conflict.initiatorHost
    val hB = conflict.responderHost

    ConflictCardShell(
        icon = Icons.Rounded.Dns,
        title = "${hA.name} (${hA.sshUser}@${hA.primaryIp}:${hA.sshPort})",
        badge = if (conflict.matchedByNaturalKey) "Mismo servidor" else "Conflicto equipo"
    ) {
        if (editable) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ChoicePill(
                    text = "Usar todo de $labelA",
                    selected = false,
                    enabled = true,
                    onClick = { onQuickSide(SyncSide.INITIATOR) },
                    modifier = Modifier.weight(1f)
                )
                ChoicePill(
                    text = "Usar todo de $labelB",
                    selected = false,
                    enabled = true,
                    onClick = { onQuickSide(SyncSide.RESPONDER) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        conflict.differingFields.forEach { field ->
            HorizontalDivider(color = BrandBorder.copy(alpha = 0.55f))
            when (field) {
                HostFieldKey.NAME -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FieldTitle("Nombre del equipo")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ChoicePill(
                                text = "$labelA: ${hA.name}",
                                selected = resolution.nameChoice == NameChoiceMode.USE_INITIATOR,
                                enabled = editable,
                                onClick = { onChange(resolution.copy(nameChoice = NameChoiceMode.USE_INITIATOR)) },
                                modifier = Modifier.weight(1f)
                            )
                            ChoicePill(
                                text = "$labelB: ${hB.name}",
                                selected = resolution.nameChoice == NameChoiceMode.USE_RESPONDER,
                                enabled = editable,
                                onClick = { onChange(resolution.copy(nameChoice = NameChoiceMode.USE_RESPONDER)) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        ChoicePill(
                            text = "Renombrar en ambos dispositivos",
                            selected = resolution.nameChoice == NameChoiceMode.CUSTOM_RENAME,
                            enabled = editable,
                            onClick = {
                                onChange(
                                    resolution.copy(
                                        nameChoice = NameChoiceMode.CUSTOM_RENAME,
                                        customName = resolution.customName.ifBlank { hA.name }
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (resolution.nameChoice == NameChoiceMode.CUSTOM_RENAME) {
                            TesshTextField(
                                value = resolution.customName,
                                onValueChange = { onChange(resolution.copy(customName = it)) },
                                label = "Nuevo nombre (se aplicará en ambos)",
                                placeholder = hA.name,
                                enabled = editable
                            )
                        }
                    }
                }

                HostFieldKey.AUTH_AND_PASSWORD -> {
                    PasswordAuthDiffBlock(
                        hA = hA,
                        hB = hB,
                        labelA = labelA,
                        labelB = labelB,
                        selectedSide = resolution.fieldChoices[field] ?: SyncSide.INITIATOR,
                        editable = editable,
                        onSelect = { side ->
                            onChange(resolution.copy(fieldChoices = resolution.fieldChoices + (field to side)))
                        }
                    )
                }

                HostFieldKey.ALTERNATIVE_ADDRESSES -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FieldTitle("Direcciones alternativas")
                        Text(
                            text = "$labelA: ${hA.alternativeAddresses.size} ruta(s) · $labelB: ${hB.alternativeAddresses.size} ruta(s)",
                            color = BrandMuted,
                            fontFamily = InterFontFamily,
                            fontSize = 11.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ChoicePill(
                                text = "Unir sin duplicados",
                                selected = resolution.altAddressesMode == AltAddressesMergeMode.MERGE_UNIQUE,
                                enabled = editable,
                                onClick = { onChange(resolution.copy(altAddressesMode = AltAddressesMergeMode.MERGE_UNIQUE)) },
                                modifier = Modifier.weight(1f)
                            )
                            ChoicePill(
                                text = labelA,
                                selected = resolution.altAddressesMode == AltAddressesMergeMode.USE_INITIATOR,
                                enabled = editable,
                                onClick = { onChange(resolution.copy(altAddressesMode = AltAddressesMergeMode.USE_INITIATOR)) },
                                modifier = Modifier.weight(1f)
                            )
                            ChoicePill(
                                text = labelB,
                                selected = resolution.altAddressesMode == AltAddressesMergeMode.USE_RESPONDER,
                                enabled = editable,
                                onClick = { onChange(resolution.copy(altAddressesMode = AltAddressesMergeMode.USE_RESPONDER)) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                else -> {
                    val valA = hostFieldDisplay(hA, field)
                    val valB = hostFieldDisplay(hB, field)
                    val chosen = resolution.fieldChoices[field] ?: SyncSide.INITIATOR
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FieldTitle(field.label)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ChoicePill(
                                text = "$labelA: $valA",
                                selected = chosen == SyncSide.INITIATOR,
                                enabled = editable,
                                onClick = {
                                    onChange(resolution.copy(fieldChoices = resolution.fieldChoices + (field to SyncSide.INITIATOR)))
                                },
                                modifier = Modifier.weight(1f)
                            )
                            ChoicePill(
                                text = "$labelB: $valB",
                                selected = chosen == SyncSide.RESPONDER,
                                enabled = editable,
                                onClick = {
                                    onChange(resolution.copy(fieldChoices = resolution.fieldChoices + (field to SyncSide.RESPONDER)))
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PasswordAuthDiffBlock(
    hA: SyncHostRecord,
    hB: SyncHostRecord,
    labelA: String,
    labelB: String,
    selectedSide: SyncSide,
    editable: Boolean,
    onSelect: (SyncSide) -> Unit
) {
    var revealA by remember(hA.id) { mutableStateOf(false) }
    var revealB by remember(hB.id) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldTitle("Autenticación y contraseña")
        PasswordOptionRow(
            deviceLabel = labelA,
            host = hA,
            selected = selectedSide == SyncSide.INITIATOR,
            revealed = revealA,
            onToggleReveal = { revealA = !revealA },
            editable = editable,
            onSelect = { onSelect(SyncSide.INITIATOR) }
        )
        PasswordOptionRow(
            deviceLabel = labelB,
            host = hB,
            selected = selectedSide == SyncSide.RESPONDER,
            revealed = revealB,
            onToggleReveal = { revealB = !revealB },
            editable = editable,
            onSelect = { onSelect(SyncSide.RESPONDER) }
        )
    }
}

@Composable
private fun PasswordOptionRow(
    deviceLabel: String,
    host: SyncHostRecord,
    selected: Boolean,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
    editable: Boolean,
    onSelect: () -> Unit
) {
    val authSummary = when (host.authType) {
        AuthType.PASSWORD -> {
            if (host.passwordBase64.isNullOrBlank()) {
                "Contraseña (sin guardar)"
            } else if (revealed) {
                decodePasswordPreview(host.passwordBase64)
            } else {
                "••••••••••••"
            }
        }
        AuthType.KEY -> "Llave SSH (${host.authKeyId?.take(8) ?: "sin asignar"})"
        AuthType.PROMPT -> "Preguntar siempre"
    }
    val dateLabel = formatTimestamp(host.passwordUpdatedAt.takeIf { it > 0L } ?: host.updatedAt)

    Surface(
        onClick = { if (editable) onSelect() },
        enabled = editable,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) BrandCrimsonBg else BrandBg,
        border = BorderStroke(1.dp, if (selected) BrandPrimary else BrandBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = deviceLabel,
                    color = if (selected) BrandCream else BrandMuted,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp
                )
                Text(
                    text = authSummary,
                    color = BrandCream,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (dateLabel.isNotEmpty()) {
                    Text(
                        text = "Editada: $dateLabel",
                        color = BrandDim,
                        fontFamily = InterFontFamily,
                        fontSize = 10.sp
                    )
                }
            }
            if (host.authType == AuthType.PASSWORD && !host.passwordBase64.isNullOrBlank()) {
                IconButton(
                    onClick = onToggleReveal,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (revealed) "Ocultar" else "Mostrar",
                        modifier = Modifier.size(18.dp),
                        tint = BrandMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun HostNameCollisionCard(
    conflict: SyncConflict.HostNameCollisionConflict,
    resolution: SyncResolution.HostNameCollisionResolution,
    labelA: String,
    labelB: String,
    editable: Boolean,
    onChange: (SyncResolution.HostNameCollisionResolution) -> Unit
) {
    ConflictCardShell(
        icon = Icons.Rounded.Dns,
        title = "Nombre repetido: \"${conflict.initiatorHost.name}\"",
        badge = "Colisión de nombre"
    ) {
        Text(
            text = "$labelA: ${conflict.initiatorHost.sshUser}@${conflict.initiatorHost.primaryIp}:${conflict.initiatorHost.sshPort}\n" +
                "$labelB: ${conflict.responderHost.sshUser}@${conflict.responderHost.primaryIp}:${conflict.responderHost.sshPort}",
            color = BrandMuted,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChoicePill(
                text = "Renombrar ambos y conservar los dos",
                selected = resolution.action == CollisionAction.RENAME_BOTH,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = CollisionAction.RENAME_BOTH)) },
                modifier = Modifier.fillMaxWidth()
            )
            ChoicePill(
                text = "Reemplazar con equipo de $labelA (${conflict.initiatorHost.primaryIp})",
                selected = resolution.action == CollisionAction.REPLACE_WITH_INITIATOR,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = CollisionAction.REPLACE_WITH_INITIATOR)) },
                modifier = Modifier.fillMaxWidth()
            )
            ChoicePill(
                text = "Reemplazar con equipo de $labelB (${conflict.responderHost.primaryIp})",
                selected = resolution.action == CollisionAction.REPLACE_WITH_RESPONDER,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = CollisionAction.REPLACE_WITH_RESPONDER)) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (resolution.action == CollisionAction.RENAME_BOTH) {
            TesshTextField(
                value = resolution.initiatorNewName,
                onValueChange = { onChange(resolution.copy(initiatorNewName = it)) },
                label = "Nombre para ${conflict.initiatorHost.primaryIp} (en ambos dispositivos)",
                enabled = editable
            )
            TesshTextField(
                value = resolution.responderNewName,
                onValueChange = { onChange(resolution.copy(responderNewName = it)) },
                label = "Nombre para ${conflict.responderHost.primaryIp} (en ambos dispositivos)",
                enabled = editable
            )
        }
    }
}

@Composable
private fun SshKeyNameConflictCard(
    conflict: SyncConflict.SshKeyNameConflict,
    resolution: SyncResolution.SshKeyNameResolution,
    labelA: String,
    labelB: String,
    editable: Boolean,
    onChange: (SyncResolution.SshKeyNameResolution) -> Unit
) {
    ConflictCardShell(
        icon = Icons.Rounded.Key,
        title = "Misma clave SSH con distinto nombre",
        badge = conflict.initiatorKey.algorithm.label
    ) {
        Text(
            text = conflict.initiatorKey.fingerprintSha256,
            color = BrandMuted,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ChoicePill(
                text = "$labelA: ${conflict.initiatorKey.name}",
                selected = resolution.nameChoice == NameChoiceMode.USE_INITIATOR,
                enabled = editable,
                onClick = { onChange(resolution.copy(nameChoice = NameChoiceMode.USE_INITIATOR)) },
                modifier = Modifier.weight(1f)
            )
            ChoicePill(
                text = "$labelB: ${conflict.responderKey.name}",
                selected = resolution.nameChoice == NameChoiceMode.USE_RESPONDER,
                enabled = editable,
                onClick = { onChange(resolution.copy(nameChoice = NameChoiceMode.USE_RESPONDER)) },
                modifier = Modifier.weight(1f)
            )
        }
        ChoicePill(
            text = "Renombrar en ambos dispositivos",
            selected = resolution.nameChoice == NameChoiceMode.CUSTOM_RENAME,
            enabled = editable,
            onClick = {
                onChange(
                    resolution.copy(
                        nameChoice = NameChoiceMode.CUSTOM_RENAME,
                        customName = resolution.customName.ifBlank { conflict.initiatorKey.name }
                    )
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
        if (resolution.nameChoice == NameChoiceMode.CUSTOM_RENAME) {
            TesshTextField(
                value = resolution.customName,
                onValueChange = { onChange(resolution.copy(customName = it)) },
                label = "Nuevo nombre de clave",
                enabled = editable
            )
        }
    }
}

@Composable
private fun SshKeyCollisionCard(
    conflict: SyncConflict.SshKeyNameCollisionConflict,
    resolution: SyncResolution.SshKeyNameCollisionResolution,
    labelA: String,
    labelB: String,
    editable: Boolean,
    onChange: (SyncResolution.SshKeyNameCollisionResolution) -> Unit
) {
    ConflictCardShell(
        icon = Icons.Rounded.Key,
        title = "Claves distintas llamadas \"${conflict.initiatorKey.name}\"",
        badge = "Colisión clave SSH"
    ) {
        Text(
            text = "$labelA: ${conflict.initiatorKey.fingerprintSha256.take(24)}...\n" +
                "$labelB: ${conflict.responderKey.fingerprintSha256.take(24)}...",
            color = BrandMuted,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            lineHeight = 15.sp
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChoicePill(
                text = "Renombrar ambas y conservar las dos",
                selected = resolution.action == CollisionAction.RENAME_BOTH,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = CollisionAction.RENAME_BOTH)) },
                modifier = Modifier.fillMaxWidth()
            )
            ChoicePill(
                text = "Reemplazar con clave de $labelA",
                selected = resolution.action == CollisionAction.REPLACE_WITH_INITIATOR,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = CollisionAction.REPLACE_WITH_INITIATOR)) },
                modifier = Modifier.fillMaxWidth()
            )
            ChoicePill(
                text = "Reemplazar con clave de $labelB",
                selected = resolution.action == CollisionAction.REPLACE_WITH_RESPONDER,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = CollisionAction.REPLACE_WITH_RESPONDER)) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (resolution.action == CollisionAction.RENAME_BOTH) {
            TesshTextField(
                value = resolution.initiatorNewName,
                onValueChange = { onChange(resolution.copy(initiatorNewName = it)) },
                label = "Nombre para clave de $labelA",
                enabled = editable
            )
            TesshTextField(
                value = resolution.responderNewName,
                onValueChange = { onChange(resolution.copy(responderNewName = it)) },
                label = "Nombre para clave de $labelB",
                enabled = editable
            )
        }
    }
}

@Composable
private fun SnippetConflictCard(
    conflict: SyncConflict.SnippetConflict,
    resolution: SyncResolution.SnippetResolution,
    labelA: String,
    labelB: String,
    editable: Boolean,
    onChange: (SyncResolution.SnippetResolution) -> Unit
) {
    ConflictCardShell(
        icon = Icons.Rounded.Terminal,
        title = "Snippet: ${conflict.initiatorSnippet.label}",
        badge = "Snippet"
    ) {
        Text(
            text = "$labelA (${conflict.initiatorSnippet.label}): ${conflict.initiatorSnippet.command}\n" +
                "$labelB (${conflict.responderSnippet.label}): ${conflict.responderSnippet.command}",
            color = BrandMuted,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChoicePill(
                text = "Usar de $labelA",
                selected = resolution.action == SnippetAction.USE_INITIATOR,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = SnippetAction.USE_INITIATOR)) },
                modifier = Modifier.fillMaxWidth()
            )
            ChoicePill(
                text = "Usar de $labelB",
                selected = resolution.action == SnippetAction.USE_RESPONDER,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = SnippetAction.USE_RESPONDER)) },
                modifier = Modifier.fillMaxWidth()
            )
            ChoicePill(
                text = "Conservar ambos con nombres distintos",
                selected = resolution.action == SnippetAction.KEEP_BOTH,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = SnippetAction.KEEP_BOTH)) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (resolution.action == SnippetAction.KEEP_BOTH) {
            TesshTextField(
                value = resolution.initiatorNewLabel,
                onValueChange = { onChange(resolution.copy(initiatorNewLabel = it)) },
                label = "Etiqueta para snippet de $labelA",
                enabled = editable
            )
            TesshTextField(
                value = resolution.responderNewLabel,
                onValueChange = { onChange(resolution.copy(responderNewLabel = it)) },
                label = "Etiqueta para snippet de $labelB",
                enabled = editable
            )
        }
    }
}

@Composable
private fun KnownHostConflictCard(
    conflict: SyncConflict.KnownHostConflict,
    resolution: SyncResolution.KnownHostResolution,
    labelA: String,
    labelB: String,
    editable: Boolean,
    onChange: (SyncResolution.KnownHostResolution) -> Unit
) {
    ConflictCardShell(
        icon = Icons.Rounded.WarningAmber,
        title = "Huella SSH distinta: ${conflict.hostAndPort}",
        badge = "Seguridad TOFU"
    ) {
        Text(
            text = "Verifica qué huella corresponde realmente al servidor antes de aceptarla:",
            color = BrandPrimary,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp
        )
        ChoicePill(
            text = "$labelA (${conflict.initiatorKnownHost.keyType})\n${conflict.initiatorKnownHost.fingerprintSha256}",
            selected = resolution.chosenSide == SyncSide.INITIATOR,
            enabled = editable,
            onClick = { onChange(resolution.copy(chosenSide = SyncSide.INITIATOR)) },
            modifier = Modifier.fillMaxWidth(),
            monospace = true
        )
        ChoicePill(
            text = "$labelB (${conflict.responderKnownHost.keyType})\n${conflict.responderKnownHost.fingerprintSha256}",
            selected = resolution.chosenSide == SyncSide.RESPONDER,
            enabled = editable,
            onClick = { onChange(resolution.copy(chosenSide = SyncSide.RESPONDER)) },
            modifier = Modifier.fillMaxWidth(),
            monospace = true
        )
    }
}

@Composable
private fun DeletionConflictCard(
    conflict: SyncConflict.DeletionConflict,
    resolution: SyncResolution.DeletionResolution,
    labelA: String,
    labelB: String,
    editable: Boolean,
    onChange: (SyncResolution.DeletionResolution) -> Unit
) {
    val deleter = if (conflict.deletedBy == SyncSide.INITIATOR) labelA else labelB
    ConflictCardShell(
        icon = Icons.Rounded.DeleteOutline,
        title = conflict.displayName,
        badge = "Eliminado en $deleter"
    ) {
        Text(
            text = "Este elemento fue eliminado en $deleter desde la última sincronización (${formatTimestamp(conflict.deletedAt)}).",
            color = BrandMuted,
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ChoicePill(
                text = "Conservar en ambos",
                selected = resolution.action == DeletionAction.KEEP_ON_BOTH,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = DeletionAction.KEEP_ON_BOTH)) },
                modifier = Modifier.weight(1f)
            )
            ChoicePill(
                text = "Eliminar en ambos",
                selected = resolution.action == DeletionAction.DELETE_ON_BOTH,
                enabled = editable,
                onClick = { onChange(resolution.copy(action = DeletionAction.DELETE_ON_BOTH)) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SettingsConflictCard(
    conflict: SyncConflict.SettingsConflict,
    resolution: SyncResolution.SettingsResolution,
    labelA: String,
    labelB: String,
    editable: Boolean,
    onChange: (SyncResolution.SettingsResolution) -> Unit,
    onQuickSide: (SyncSide) -> Unit
) {
    ConflictCardShell(
        icon = Icons.Rounded.Settings,
        title = "Ajustes distintos (${conflict.diffs.size})",
        badge = "Ajustes"
    ) {
        if (editable) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ChoicePill(
                    text = "Todos de $labelA",
                    selected = false,
                    enabled = true,
                    onClick = { onQuickSide(SyncSide.INITIATOR) },
                    modifier = Modifier.weight(1f)
                )
                ChoicePill(
                    text = "Todos de $labelB",
                    selected = false,
                    enabled = true,
                    onClick = { onQuickSide(SyncSide.RESPONDER) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        conflict.diffs.forEach { diff ->
            val selected = resolution.fieldChoices[diff.key] ?: SyncSide.INITIATOR
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FieldTitle(diff.label)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChoicePill(
                        text = "$labelA: ${diff.initiatorDisplay}",
                        selected = selected == SyncSide.INITIATOR,
                        enabled = editable,
                        onClick = {
                            onChange(resolution.copy(fieldChoices = resolution.fieldChoices + (diff.key to SyncSide.INITIATOR)))
                        },
                        modifier = Modifier.weight(1f)
                    )
                    ChoicePill(
                        text = "$labelB: ${diff.responderDisplay}",
                        selected = selected == SyncSide.RESPONDER,
                        enabled = editable,
                        onClick = {
                            onChange(resolution.copy(fieldChoices = resolution.fieldChoices + (diff.key to SyncSide.RESPONDER)))
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ConflictCardShell(
    icon: ImageVector,
    title: String,
    badge: String,
    content: @Composable () -> Unit
) {
    TesshCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = BrandPrimary
                )
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    color = BrandCream,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                TesshBadge(text = badge, highlighted = true)
            }
            content()
        }
    }
}

@Composable
private fun FieldTitle(text: String) {
    Text(
        text = text,
        color = BrandMuted,
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp
    )
}

@Composable
private fun ChoicePill(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    monospace: Boolean = false
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 40.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) BrandCrimsonBg else BrandElevated,
        border = BorderStroke(1.dp, if (selected) BrandPrimary else BrandBorder)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = text,
                color = if (selected) BrandCream else BrandMuted,
                fontFamily = if (monospace) JetBrainsMonoFontFamily else InterFontFamily,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

private fun hostFieldDisplay(host: SyncHostRecord, field: HostFieldKey): String = when (field) {
    HostFieldKey.NAME -> host.name
    HostFieldKey.PRIMARY_IP -> host.primaryIp
    HostFieldKey.SSH_PORT -> host.sshPort.toString()
    HostFieldKey.SSH_USER -> host.sshUser
    HostFieldKey.OS_LABEL -> host.osLabel.ifBlank { "(vacío)" }
    HostFieldKey.HOST_TYPE -> host.hostType.label
    HostFieldKey.PARENT_HOST_OR_MAC -> host.parentHostOrMac.ifBlank { "(vacío)" }
    HostFieldKey.PRIMARY_VIEWER_URI -> host.primaryViewerUri.ifBlank { "(vacío)" }
    HostFieldKey.AUTH_AND_PASSWORD -> host.authType.name
    HostFieldKey.ALTERNATIVE_ADDRESSES -> "${host.alternativeAddresses.size}"
}

private fun decodePasswordPreview(b64: String): String = runCatching {
    val bytes = SyncCrypto.fromBase64(b64)
    try {
        String(bytes, StandardCharsets.UTF_8)
    } finally {
        bytes.fill(0)
    }
}.getOrDefault("(ilegible)")

private fun formatTimestamp(millis: Long): String {
    if (millis <= 0L) return ""
    val formatter = SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault())
    return formatter.format(Date(millis))
}
