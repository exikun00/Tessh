package com.exikun00.tessh.ui.sync

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.sync.SyncSessionState
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshCard
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncPairingStep(
    state: SyncSessionState.AwaitingPairingConfirm,
    onRequestBiometricAndConfirm: () -> Unit,
    onConfirmPairing: () -> Unit,
    onCancel: () -> Unit
) {
    val formattedSas = if (state.sasCode.length == 6) {
        "${state.sasCode.substring(0, 3)} ${state.sasCode.substring(3)}"
    } else {
        state.sasCode
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TesshCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = BrandCrimsonBg,
                    border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.45f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = BrandPrimary
                        )
                    }
                }

                Text(
                    text = "Verifica el código de seguridad",
                    color = BrandCream,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Comprueba que ${state.peerDeviceName} muestra exactamente este mismo código antes de continuar. El canal usa cifrado E2EE X25519 + AES-256-GCM.",
                    color = BrandMuted,
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    textAlign = TextAlign.Center
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = BrandBg,
                    border = BorderStroke(1.5.dp, BrandPrimary.copy(alpha = 0.65f))
                ) {
                    Text(
                        text = formattedSas,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        color = BrandCream,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 34.sp,
                        letterSpacing = 4.sp,
                        textAlign = TextAlign.Center
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Categorías incluidas en esta sincronización:",
                        color = BrandMuted,
                        fontFamily = InterFontFamily,
                        fontSize = 11.sp
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.categories.forEach { cat ->
                            TesshBadge(text = cat.label, highlighted = true)
                        }
                    }
                }

                // Peer confirmation status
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
                                color = BrandMuted
                            )
                        }
                        Text(
                            text = if (state.peerConfirmed) {
                                "${state.peerDeviceName} ya confirmó el código"
                            } else {
                                "Esperando confirmación en ${state.peerDeviceName}..."
                            },
                            color = BrandCream,
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp
                        )
                    }
                }

                if (state.biometricRequired && !state.biometricVerified) {
                    TesshPrimaryButton(
                        text = "Verificar identidad y confirmar",
                        onClick = onRequestBiometricAndConfirm,
                        modifier = Modifier.fillMaxWidth(),
                        pillShape = false,
                        leadingIcon = Icons.Rounded.Fingerprint
                    )
                } else {
                    TesshPrimaryButton(
                        text = if (state.localConfirmed) {
                            "Confirmado — esperando al otro dispositivo"
                        } else {
                            "Los códigos coinciden"
                        },
                        onClick = onConfirmPairing,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.localConfirmed,
                        isLoading = state.localConfirmed,
                        pillShape = false,
                        leadingIcon = Icons.Rounded.CheckCircle
                    )
                }

                TesshNeutralButton(
                    text = "Cancelar",
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
