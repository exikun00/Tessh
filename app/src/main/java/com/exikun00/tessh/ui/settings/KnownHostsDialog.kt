package com.exikun00.tessh.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshCrimsonTintedButton
import com.exikun00.tessh.ui.components.TesshIconSquareButton
import com.exikun00.tessh.ui.components.TesshModalSheetOrDialog
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandDim
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily
import com.exikun00.tessh.ui.theme.TesshMonoStyles
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun KnownHostsDialog(
    knownHosts: List<KnownHost>,
    onDeleteKnownHost: (String) -> Unit,
    onRequestClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val dateFormatter = remember {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault())
    }

    val subtitle = when (knownHosts.size) {
        0 -> "Sin huellas SSH registradas"
        1 -> "1 huella confiable almacenada (TOFU)"
        else -> "${knownHosts.size} huellas confiables almacenadas (TOFU)"
    }

    TesshModalSheetOrDialog(
        title = "Hosts Conocidos",
        subtitle = subtitle,
        onDismissRequest = onDismiss,
        maxWidth = 560.dp,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (knownHosts.isNotEmpty()) {
                    TesshCrimsonTintedButton(
                        text = "Limpiar todos",
                        onClick = onRequestClearAll,
                        modifier = Modifier.weight(1f),
                        leadingIcon = Icons.Rounded.DeleteSweep
                    )
                }
                TesshNeutralButton(
                    text = "Cerrar",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    ) {
        if (knownHosts.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = BrandBg,
                border = BorderStroke(1.dp, BrandBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                        tint = BrandDim
                    )
                    Text(
                        text = "No hay hosts conocidos guardados",
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "Al conectarte por primera vez a un servidor SSH, su huella SHA256 se registrará automáticamente para protegerte ante cambios inesperados.",
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                knownHosts.forEach { host ->
                    KnownHostItemCard(
                        knownHost = host,
                        formattedDate = remember(host.trustedAt) {
                            if (host.trustedAt > 0L) {
                                dateFormatter.format(Date(host.trustedAt))
                            } else {
                                null
                            }
                        },
                        onDelete = { onDeleteKnownHost(host.hostAndPort) }
                    )
                }
            }
        }
    }
}

@Composable
private fun KnownHostItemCard(
    knownHost: KnownHost,
    formattedDate: String?,
    onDelete: () -> Unit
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
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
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
                        text = knownHost.hostAndPort,
                        modifier = Modifier.weight(1f, fill = false),
                        color = BrandCream,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TesshBadge(
                        text = knownHost.keyType,
                        highlighted = true,
                        monospace = true
                    )
                }

                Text(
                    text = knownHost.fingerprintSha256,
                    color = BrandMuted,
                    style = TesshMonoStyles.fingerprint
                )

                if (!formattedDate.isNullOrBlank()) {
                    Text(
                        text = "Confiado: $formattedDate",
                        color = BrandDim,
                        fontFamily = InterFontFamily,
                        fontSize = 11.sp
                    )
                }
            }

            TesshIconSquareButton(
                icon = Icons.Rounded.DeleteOutline,
                contentDescription = "Eliminar huella de ${knownHost.hostAndPort}",
                onClick = onDelete,
                size = 40.dp,
                tint = BrandPrimary
            )
        }
    }
}
