package com.exikun00.tessh.ui.credentials

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.presentation.HostCredentialItem
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshModalSheetOrDialog
import com.exikun00.tessh.ui.components.TesshPasswordField
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.components.TesshTextField
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily

@Composable
internal fun EditCredentialModal(
    item: HostCredentialItem,
    availableKeys: List<SshKeyRecord>,
    onDismiss: () -> Unit,
    onSave: (AuthType, String?, CharArray?) -> Unit
) {
    var selectedAuthType by remember(item.host.id) { mutableStateOf(item.host.authType) }
    var selectedKeyId by remember(item.host.id, availableKeys) {
        mutableStateOf(item.host.authKeyId ?: availableKeys.firstOrNull()?.id)
    }
    var password by remember(item.host.id) { mutableStateOf("") }
    var validationError by remember(item.host.id) { mutableStateOf<String?>(null) }

    val authOptions = remember {
        listOf(
            AuthType.PROMPT to "Pedir al conectar",
            AuthType.KEY to "Llave SSH",
            AuthType.PASSWORD to "Contraseña"
        )
    }

    fun attemptSave() {
        when (selectedAuthType) {
            AuthType.KEY -> {
                if (selectedKeyId.isNullOrBlank()) {
                    validationError = "Selecciona una llave SSH guardada."
                    return
                }
                onSave(AuthType.KEY, selectedKeyId, null)
            }

            AuthType.PASSWORD -> {
                if (password.isEmpty() && !item.hasSavedPassword) {
                    validationError = "Ingresa una contraseña para guardar."
                    return
                }
                val chars = if (password.isNotEmpty()) password.toCharArray() else null
                password = ""
                onSave(AuthType.PASSWORD, null, chars)
            }

            AuthType.PROMPT -> {
                password = ""
                onSave(AuthType.PROMPT, null, null)
            }
        }
    }

    TesshModalSheetOrDialog(
        title = "Editar Credencial",
        subtitle = "${item.host.name} • ${item.host.sshUser}@${item.resolvedEndpoint.ip}",
        onDismissRequest = onDismiss,
        maxWidth = 480.dp,
        footer = {
            TesshPrimaryButton(
                text = "Guardar Credencial",
                onClick = ::attemptSave,
                modifier = Modifier.fillMaxWidth(),
                pillShape = true
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Tipo de acceso",
                color = BrandMuted,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                authOptions.forEach { (type, label) ->
                    val isSelected = selectedAuthType == type
                    Surface(
                        onClick = {
                            selectedAuthType = type
                            validationError = null
                            if (type == AuthType.KEY && selectedKeyId == null) {
                                selectedKeyId = availableKeys.firstOrNull()?.id
                            }
                        },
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

        when (selectedAuthType) {
            AuthType.PROMPT -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = BrandBg,
                    border = BorderStroke(1.dp, BrandBorder)
                ) {
                    Text(
                        text = "No se almacenará ninguna contraseña. TESSH solicitará la contraseña cada vez que te conectes a este equipo.",
                        modifier = Modifier.padding(12.dp),
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            AuthType.KEY -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Seleccionar llave SSH",
                        color = if (validationError != null) BrandPrimary else BrandMuted,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp
                    )
                    if (availableKeys.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = BrandBg,
                            border = BorderStroke(
                                1.dp,
                                if (validationError != null) BrandPrimary else BrandBorder
                            )
                        ) {
                            Text(
                                text = "Aún no tienes llaves SSH generadas. Usa '+ Generar Llave' para crear una.",
                                modifier = Modifier.padding(12.dp),
                                color = BrandMuted,
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                lineHeight = 18.sp
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            availableKeys.forEach { key ->
                                val isSelected = selectedKeyId == key.id
                                Surface(
                                    onClick = {
                                        selectedKeyId = key.id
                                        validationError = null
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSelected) BrandCrimsonBg else BrandBg,
                                    border = BorderStroke(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) BrandPrimary else BrandBorder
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
                    if (validationError != null) {
                        Text(
                            text = validationError.orEmpty(),
                            color = BrandPrimary,
                            fontFamily = InterFontFamily,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            AuthType.PASSWORD -> {
                TesshPasswordField(
                    value = password,
                    onValueChange = {
                        password = it
                        validationError = null
                    },
                    label = "Contraseña SSH",
                    placeholder = if (item.hasSavedPassword) {
                        "Dejar vacío para conservar la actual"
                    } else {
                        "Ingresa la contraseña"
                    },
                    isError = validationError != null,
                    supportingText = validationError,
                    onImeAction = ::attemptSave
                )
            }
        }
    }
}

@Composable
internal fun GenerateSshKeyModal(
    isGenerating: Boolean,
    onDismiss: () -> Unit,
    onGenerate: (String, SshKeyAlgorithm) -> Unit
) {
    var keyName by remember { mutableStateOf("") }
    var selectedAlgorithm by remember { mutableStateOf(SshKeyAlgorithm.ED25519) }
    var nameError by remember { mutableStateOf<String?>(null) }

    val algorithms = remember {
        listOf(
            SshKeyAlgorithm.ED25519,
            SshKeyAlgorithm.RSA_4096,
            SshKeyAlgorithm.ECDSA
        )
    }

    fun attemptGenerate() {
        val trimmed = keyName.trim()
        if (trimmed.isEmpty()) {
            nameError = "Ingresa un nombre para la llave"
            return
        }
        onGenerate(trimmed, selectedAlgorithm)
    }

    TesshModalSheetOrDialog(
        title = "Generar Llave SSH",
        subtitle = "La clave privada se cifra de forma segura en el almacén local",
        onDismissRequest = { if (!isGenerating) onDismiss() },
        maxWidth = 460.dp,
        footer = {
            TesshPrimaryButton(
                text = if (isGenerating) "Generando llave..." else "Generar Llave",
                onClick = ::attemptGenerate,
                modifier = Modifier.fillMaxWidth(),
                isLoading = isGenerating,
                pillShape = true
            )
        }
    ) {
        TesshTextField(
            value = keyName,
            onValueChange = {
                keyName = it
                nameError = null
            },
            label = "Nombre de la llave",
            placeholder = "Ej: servidor_produccion",
            monospace = true,
            enabled = !isGenerating,
            isError = nameError != null,
            supportingText = nameError
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Tipo de algoritmo",
                color = BrandMuted,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                algorithms.forEach { algorithm ->
                    val isSelected = selectedAlgorithm == algorithm
                    Surface(
                        onClick = {
                            if (!isGenerating) {
                                selectedAlgorithm = algorithm
                            }
                        },
                        enabled = !isGenerating,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) BrandCrimsonBg else BrandBg,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) BrandPrimary else BrandBorder
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = algorithm.label,
                                color = if (isSelected) BrandCream else BrandMuted,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (selectedAlgorithm == SshKeyAlgorithm.RSA_4096) {
                Text(
                    text = "RSA 4096 ofrece compatibilidad clásica y puede tardar unos segundos en generarse.",
                    color = BrandMuted,
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}
