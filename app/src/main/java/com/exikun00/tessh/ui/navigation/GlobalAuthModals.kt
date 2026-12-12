package com.exikun00.tessh.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.model.ConnectionProtocol
import com.exikun00.tessh.presentation.AuthPromptState
import com.exikun00.tessh.presentation.HostKeyWarningState
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshModalSheetOrDialog
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPasswordField
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily
import com.exikun00.tessh.ui.theme.TesshMonoStyles

@Composable
fun GlobalAuthPromptModal(
    state: AuthPromptState,
    onSubmit: (password: CharArray, savePassword: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember(state.hostId, state.protocol) { mutableStateOf("") }
    var savePassword by remember(state.hostId, state.protocol) { mutableStateOf(false) }

    val protocolLabel = when (state.protocol) {
        ConnectionProtocol.SSH -> "SSH"
        ConnectionProtocol.VIEWER -> "Remote Viewer"
    }

    val submitAction = {
        if (password.isNotEmpty() && !state.isSubmitting) {
            onSubmit(password.toCharArray(), savePassword)
        }
    }

    TesshModalSheetOrDialog(
        title = "Autenticación Requerida",
        subtitle = "Ingresa las credenciales para establecer la conexión",
        onDismissRequest = { if (!state.isSubmitting) onDismiss() },
        maxWidth = 460.dp,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TesshNeutralButton(
                    text = "Cancelar",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    enabled = !state.isSubmitting
                )
                TesshPrimaryButton(
                    text = "Conectar",
                    onClick = submitAction,
                    modifier = Modifier.weight(1.35f),
                    enabled = password.isNotEmpty(),
                    isLoading = state.isSubmitting,
                    pillShape = true
                )
            }
        }
    ) {
        // Target server banner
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier.size(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = BrandCrimsonBg,
                    border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.45f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = BrandPrimary
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "${state.sshUser}@${state.effectiveIp} (${state.hostName})",
                        color = BrandCream,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TesshBadge(
                    text = protocolLabel,
                    highlighted = true,
                    monospace = true
                )
            }
        }

        // Password field
        TesshPasswordField(
            value = password,
            onValueChange = { password = it },
            label = "Contraseña",
            placeholder = "Introduce la contraseña",
            enabled = !state.isSubmitting,
            isError = !state.errorMessage.isNullOrBlank(),
            supportingText = state.errorMessage,
            imeAction = ImeAction.Done,
            onImeAction = submitAction
        )

        // Save password checkbox
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = !state.isSubmitting) { savePassword = !savePassword }
                .defaultMinSize(minHeight = 44.dp)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Checkbox(
                checked = savePassword,
                onCheckedChange = { if (!state.isSubmitting) savePassword = it },
                enabled = !state.isSubmitting,
                colors = CheckboxDefaults.colors(
                    checkedColor = BrandPrimary,
                    uncheckedColor = BrandBorder,
                    checkmarkColor = BrandCream
                )
            )
            Text(
                text = "Guardar contraseña para futuras conexiones",
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
fun GlobalHostKeyWarningDialog(
    state: HostKeyWarningState,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    TesshModalSheetOrDialog(
        title = "Advertencia de Host Key",
        subtitle = "La huella criptográfica del servidor no coincide",
        onDismissRequest = onDismiss,
        maxWidth = 500.dp,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TesshNeutralButton(
                    text = "Cancelar",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                TesshPrimaryButton(
                    text = "Confiar y Conectar",
                    onClick = onAccept,
                    modifier = Modifier.weight(1.4f),
                    pillShape = true
                )
            }
        }
    ) {
        // Alert callout
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = BrandCrimsonBg,
            border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.55f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = BrandPrimary
                )
                Text(
                    text = "La clave SSH de ${state.hostName} cambió respecto a la guardada. Esto puede indicar un servidor reinstalado o un posible ataque Man-in-the-Middle (MITM). Verifica la huella antes de continuar.",
                    color = BrandCream,
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        // Fingerprint comparison block
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = BrandBg,
            border = BorderStroke(1.dp, BrandBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = state.hostAndPort,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        color = BrandCream,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TesshBadge(
                        text = state.keyType,
                        highlighted = true,
                        monospace = true
                    )
                }

                HorizontalDivider(thickness = 1.dp, color = BrandBorder.copy(alpha = 0.65f))

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "Huella esperada (guardada)",
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp
                    )
                    Text(
                        text = state.expectedFingerprint,
                        color = BrandMuted,
                        style = TesshMonoStyles.fingerprint
                    )
                }

                HorizontalDivider(thickness = 1.dp, color = BrandBorder.copy(alpha = 0.65f))

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "Huella recibida (nueva)",
                        color = BrandPrimary,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp
                    )
                    Text(
                        text = state.actualFingerprint,
                        color = BrandCream,
                        style = TesshMonoStyles.fingerprint
                    )
                }
            }
        }
    }
}
