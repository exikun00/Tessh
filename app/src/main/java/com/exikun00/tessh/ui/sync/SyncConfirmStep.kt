package com.exikun00.tessh.ui.sync

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.sync.SyncSessionState
import com.exikun00.tessh.domain.sync.SyncSummaryKind
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshCard
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandDim
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncConfirmStep(
    state: SyncSessionState.AwaitingDualCommitConfirm,
    onConfirmCommit: () -> Unit,
    onCancel: () -> Unit
) {
    val plan = state.plan
    val added = plan.summaryItems.count { it.kind == SyncSummaryKind.ADDED }
    val updated = plan.summaryItems.count { it.kind == SyncSummaryKind.UPDATED || it.kind == SyncSummaryKind.SETTINGS }
    val renamed = plan.summaryItems.count { it.kind == SyncSummaryKind.RENAMED }
    val deleted = plan.summaryItems.count { it.kind == SyncSummaryKind.DELETED }
    val shortHash = plan.planHash.take(8).uppercase()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TesshCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = BrandPrimary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Confirmación final en ambos dispositivos",
                            color = BrandCream,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Nada se guardará hasta que tanto este dispositivo como ${state.peerDeviceName} pulsen Confirmar.",
                            color = BrandMuted,
                            fontFamily = InterFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                    TesshBadge(text = "#$shortHash", highlighted = true, monospace = true)
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (added > 0) TesshBadge(text = "+$added nuevos", highlighted = true, monospace = true)
                    if (updated > 0) TesshBadge(text = "~$updated actualizados", highlighted = true, monospace = true)
                    if (renamed > 0) TesshBadge(text = "⇄$renamed renombrados", highlighted = true, monospace = true)
                    if (deleted > 0) TesshBadge(text = "-$deleted eliminados", highlighted = true, monospace = true)
                    if (plan.summaryItems.isEmpty()) {
                        TesshBadge(text = "Sin cambios pendientes", highlighted = false)
                    }
                }

                if (plan.summaryItems.isNotEmpty()) {
                    HorizontalDivider(color = BrandBorder.copy(alpha = 0.6f))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        plan.summaryItems.forEach { item ->
                            val prefix = when (item.kind) {
                                SyncSummaryKind.ADDED -> "+"
                                SyncSummaryKind.UPDATED -> "~"
                                SyncSummaryKind.RENAMED -> "⇄"
                                SyncSummaryKind.DELETED -> "-"
                                SyncSummaryKind.SETTINGS -> "⚙"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = prefix,
                                    color = BrandPrimary,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        color = BrandCream,
                                        fontFamily = InterFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = item.detail,
                                        color = BrandMuted,
                                        fontFamily = InterFontFamily,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Ambos dispositivos ya están al día con los mismos datos.",
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp
                    )
                }

                // Peer confirmation indicator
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.peerConfirmed) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = BrandPrimary
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = BrandDim
                            )
                        }
                        Text(
                            text = if (state.peerConfirmed) {
                                "${state.peerDeviceName} ya confirmó este plan (#$shortHash)"
                            } else {
                                "Esperando confirmación de ${state.peerDeviceName}..."
                            },
                            color = BrandCream,
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp
                        )
                    }
                }

                TesshPrimaryButton(
                    text = if (state.localConfirmed) {
                        "Confirmado — esperando a ${state.peerDeviceName}"
                    } else {
                        "Confirmar y aplicar cambios"
                    },
                    onClick = onConfirmCommit,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.localConfirmed,
                    isLoading = state.localConfirmed,
                    pillShape = false,
                    leadingIcon = Icons.Rounded.CheckCircle
                )
                TesshNeutralButton(
                    text = "Cancelar",
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
