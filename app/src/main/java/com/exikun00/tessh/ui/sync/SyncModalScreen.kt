package com.exikun00.tessh.ui.sync

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.sync.DiscoveredSyncDevice
import com.exikun00.tessh.domain.sync.SyncCategory
import com.exikun00.tessh.domain.sync.SyncResolution
import com.exikun00.tessh.domain.sync.SyncSessionState
import com.exikun00.tessh.domain.sync.SyncSide
import com.exikun00.tessh.ui.components.BiometricHelper
import com.exikun00.tessh.ui.components.BiometricResult
import com.exikun00.tessh.ui.components.TesshCard
import com.exikun00.tessh.ui.components.TesshIconSquareButton
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.components.findFragmentActivity
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.BrandSurface
import com.exikun00.tessh.ui.theme.InterFontFamily

@Composable
fun SyncModalScreen(
    sessionState: SyncSessionState,
    onClose: () -> Unit,
    onRetryDiscovery: () -> Unit,
    onToggleCategory: (SyncCategory) -> Unit,
    onConnectDevice: (DiscoveredSyncDevice) -> Unit,
    onConnectManual: (String, Int) -> Unit,
    onBiometricVerified: () -> Unit,
    onConfirmPairing: () -> Unit,
    onUpdateResolution: (SyncResolution) -> Unit,
    onQuickHostSide: (String, SyncSide) -> Unit,
    onQuickSettingsSide: (SyncSide) -> Unit,
    onProceedToConfirm: () -> Unit,
    onConfirmCommit: () -> Unit,
    onCancelSession: () -> Unit,
    onNotifyMessage: (String) -> Unit
) {
    val context = LocalContext.current

    // Protect sync screen with FLAG_SECURE so passwords/keys cannot be captured in screenshots/recents
    DisposableEffect(context) {
        val window = context.findFragmentActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    BackHandler {
        onClose()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandBg)
    ) {
        // Top Bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = BrandSurface,
            contentColor = BrandCream
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .defaultMinSize(minHeight = 62.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = BrandCrimsonBg,
                        border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.45f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = BrandPrimary
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Sincronizar dispositivos",
                            color = BrandCream,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Wi-Fi local cifrado E2EE · Bidireccional",
                            color = BrandMuted,
                            fontFamily = InterFontFamily,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TesshIconSquareButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "Cerrar sincronización",
                        onClick = onClose,
                        size = 40.dp
                    )
                }
                HorizontalDivider(thickness = 1.dp, color = BrandBorder)
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxWidth()
            ) {
                when (sessionState) {
                    SyncSessionState.Idle -> {
                        SyncProgressCard(
                            title = "Iniciando servicio de sincronización...",
                            subtitle = "Preparando red local segura."
                        )
                    }

                    is SyncSessionState.Discovering -> {
                        SyncDiscoveryStep(
                            state = sessionState,
                            onToggleCategory = onToggleCategory,
                            onConnectDevice = onConnectDevice,
                            onConnectManual = onConnectManual
                        )
                    }

                    is SyncSessionState.Connecting -> {
                        SyncProgressCard(
                            title = "Conectando con ${sessionState.targetName}...",
                            subtitle = "Estableciendo intercambio de claves efímeras X25519.",
                            onCancel = onCancelSession
                        )
                    }

                    is SyncSessionState.AwaitingPairingConfirm -> {
                        SyncPairingStep(
                            state = sessionState,
                            onRequestBiometricAndConfirm = {
                                val activity = context.findFragmentActivity()
                                if (activity == null) {
                                    onNotifyMessage("No se pudo iniciar la verificación biométrica")
                                } else {
                                    BiometricHelper.authenticate(
                                        activity = activity,
                                        title = "Autorizar sincronización",
                                        subtitle = "Confirma tu identidad para sincronizar contraseñas y claves SSH",
                                        allowDeviceCredential = true
                                    ) { result ->
                                        when (result) {
                                            BiometricResult.Success -> {
                                                onBiometricVerified()
                                                onConfirmPairing()
                                            }
                                            BiometricResult.Cancelled -> Unit
                                            is BiometricResult.Error -> onNotifyMessage(result.message)
                                        }
                                    }
                                }
                            },
                            onConfirmPairing = onConfirmPairing,
                            onCancel = onCancelSession
                        )
                    }

                    is SyncSessionState.ExchangingSnapshots -> {
                        SyncProgressCard(
                            title = "Comparando datos con ${sessionState.peerDeviceName}...",
                            subtitle = "Intercambiando snapshots cifrados y comprobando conflictos.",
                            onCancel = onCancelSession
                        )
                    }

                    is SyncSessionState.ResolvingConflicts -> {
                        SyncConflictsStep(
                            state = sessionState,
                            onUpdateResolution = onUpdateResolution,
                            onQuickHostSide = onQuickHostSide,
                            onQuickSettingsSide = onQuickSettingsSide,
                            onProceedToConfirm = onProceedToConfirm,
                            onCancel = onCancelSession
                        )
                    }

                    is SyncSessionState.AwaitingDualCommitConfirm -> {
                        SyncConfirmStep(
                            state = sessionState,
                            onConfirmCommit = onConfirmCommit,
                            onCancel = onCancelSession
                        )
                    }

                    is SyncSessionState.Applying -> {
                        SyncProgressCard(
                            title = "Aplicando cambios de forma atómica...",
                            subtitle = "Guardando en base de datos y bóveda cifrada."
                        )
                    }

                    is SyncSessionState.Completed -> {
                        TesshCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp),
                                    tint = BrandPrimary
                                )
                                Text(
                                    text = "Sincronización completada",
                                    color = BrandCream,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    text = "Este dispositivo y ${sessionState.peerDeviceName} ahora tienen los mismos datos (${sessionState.plan.summaryItems.size} operación(es) aplicadas).",
                                    color = BrandMuted,
                                    fontFamily = InterFontFamily,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    textAlign = TextAlign.Center
                                )
                                if (sessionState.biometricSettingAdjusted) {
                                    Text(
                                        text = "Aviso: El bloqueo biométrico se mantuvo desactivado en este dispositivo porque no tiene biometría/clave configurada.",
                                        color = BrandPrimary,
                                        fontFamily = InterFontFamily,
                                        fontSize = 11.sp,
                                        textAlign = TextAlign.Center
                                    )
                                }
                                TesshPrimaryButton(
                                    text = "Listo",
                                    onClick = onClose,
                                    modifier = Modifier.fillMaxWidth(),
                                    pillShape = false
                                )
                            }
                        }
                    }

                    is SyncSessionState.Failed -> {
                        TesshCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(42.dp),
                                    tint = BrandPrimary
                                )
                                Text(
                                    text = if (sessionState.wasCancelled) {
                                        "Sincronización cancelada"
                                    } else {
                                        "No se pudo completar"
                                    },
                                    color = BrandCream,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    text = sessionState.message,
                                    color = BrandMuted,
                                    fontFamily = InterFontFamily,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "No se ha modificado ningún dato local.",
                                    color = BrandMuted,
                                    fontFamily = InterFontFamily,
                                    fontSize = 11.sp
                                )
                                TesshPrimaryButton(
                                    text = "Volver a buscar dispositivos",
                                    onClick = onRetryDiscovery,
                                    modifier = Modifier.fillMaxWidth(),
                                    pillShape = false,
                                    leadingIcon = Icons.Rounded.Refresh
                                )
                                TesshNeutralButton(
                                    text = "Cerrar",
                                    onClick = onClose,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncProgressCard(
    title: String,
    subtitle: String,
    onCancel: (() -> Unit)? = null
) {
    TesshCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(34.dp),
                strokeWidth = 3.dp,
                color = BrandPrimary
            )
            Text(
                text = title,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                color = BrandMuted,
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
            if (onCancel != null) {
                TesshNeutralButton(
                    text = "Cancelar",
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
