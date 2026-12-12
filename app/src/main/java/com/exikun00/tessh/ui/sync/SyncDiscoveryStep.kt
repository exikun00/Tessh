package com.exikun00.tessh.ui.sync

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.sync.DiscoveredSyncDevice
import com.exikun00.tessh.domain.sync.SyncCategory
import com.exikun00.tessh.domain.sync.SyncSessionState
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncDiscoveryStep(
    state: SyncSessionState.Discovering,
    onToggleCategory: (SyncCategory) -> Unit,
    onConnectDevice: (DiscoveredSyncDevice) -> Unit,
    onConnectManual: (String, Int) -> Unit
) {
    var showManualConnect by remember { mutableStateOf(false) }
    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Local endpoint info card
        TesshCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = BrandPrimary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Este dispositivo está visible en Wi-Fi",
                            color = BrandCream,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "Abre Sincronizar dispositivos en el otro equipo Tessh en la misma red.",
                            color = BrandMuted,
                            fontFamily = InterFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = BrandPrimary
                    )
                }

                HorizontalDivider(color = BrandBorder.copy(alpha = 0.6f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.localIdentity.deviceName,
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp
                    )
                    val primaryAddress = state.localAddresses.firstOrNull()
                    TesshBadge(
                        text = if (primaryAddress != null) {
                            "$primaryAddress:${state.serverPort}"
                        } else {
                            "Puerto ${state.serverPort}"
                        },
                        highlighted = true,
                        monospace = true
                    )
                }
                if (state.localAddresses.size > 1) {
                    Text(
                        text = "Otras IPs: ${state.localAddresses.drop(1).joinToString(", ") { "$it:${state.serverPort}" }}",
                        color = BrandMuted,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp
                    )
                }
            }
        }

        // Categories to sync
        TesshCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Qué sincronizar",
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    TesshBadge(
                        text = "${state.selectedCategories.size}/${SyncCategory.entries.size}",
                        highlighted = true,
                        monospace = true
                    )
                }
                Text(
                    text = "Desmarca categorías que prefieras mantener separadas (p. ej. Ajustes entre móvil y tablet).",
                    color = BrandMuted,
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncCategory.entries.forEach { category ->
                        val selected = category in state.selectedCategories
                        Surface(
                            onClick = { onToggleCategory(category) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) BrandCrimsonBg else BrandElevated,
                            border = BorderStroke(
                                1.dp,
                                if (selected) BrandPrimary else BrandBorder
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = BrandPrimary
                                    )
                                }
                                Text(
                                    text = category.label,
                                    color = if (selected) BrandCream else BrandMuted,
                                    fontFamily = InterFontFamily,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // Discovered devices
        TesshCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Dispositivos detectados",
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    TesshBadge(
                        text = "${state.discoveredDevices.size}",
                        highlighted = state.discoveredDevices.isNotEmpty(),
                        monospace = true
                    )
                }

                if (state.discoveredDevices.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = BrandBg,
                        border = BorderStroke(1.dp, BrandBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Devices,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                                tint = BrandMuted
                            )
                            Text(
                                text = "Buscando dispositivos Tessh en Wi-Fi...",
                                color = BrandCream,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "Si estás en hotspot o VPN/Tailscale, usa conexión manual abajo.",
                                color = BrandDim,
                                fontFamily = InterFontFamily,
                                fontSize = 11.sp
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.discoveredDevices.forEach { device ->
                            Surface(
                                onClick = { onConnectDevice(device) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = BrandBg,
                                border = BorderStroke(1.dp, BrandBorder)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Devices,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = BrandPrimary
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = device.deviceName,
                                            color = BrandCream,
                                            fontFamily = InterFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${device.hostAddress}:${device.port}",
                                            color = BrandMuted,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.sp
                                        )
                                    }
                                    TesshBadge(text = "Conectar", highlighted = true)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Manual IP:port fallback
        TesshCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lan,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = BrandPrimary
                        )
                        Text(
                            text = "Conexión manual (Hotspot / VPN)",
                            color = BrandCream,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                    TesshNeutralButton(
                        text = if (showManualConnect) "Ocultar" else "Ingresar IP",
                        onClick = { showManualConnect = !showManualConnect }
                    )
                }

                if (showManualConnect) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TesshTextField(
                            value = manualHost,
                            onValueChange = { manualHost = it },
                            modifier = Modifier.weight(2f),
                            label = "IP del otro dispositivo",
                            placeholder = "192.168.1.42",
                            monospace = true
                        )
                        TesshTextField(
                            value = manualPort,
                            onValueChange = { raw -> manualPort = raw.filter { it.isDigit() }.take(5) },
                            modifier = Modifier.weight(1f),
                            label = "Puerto",
                            placeholder = "54321",
                            monospace = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                    val parsedPort = manualPort.toIntOrNull()
                    val canConnect = manualHost.trim().isNotEmpty() && parsedPort != null && parsedPort in 1..65535
                    Spacer(modifier = Modifier.height(2.dp))
                    TesshPrimaryButton(
                        text = "Conectar manualmente",
                        onClick = {
                            if (canConnect) {
                                onConnectManual(manualHost.trim(), parsedPort!!)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = canConnect,
                        pillShape = false,
                        leadingIcon = Icons.Rounded.Link
                    )
                }
            }
        }
    }
}
