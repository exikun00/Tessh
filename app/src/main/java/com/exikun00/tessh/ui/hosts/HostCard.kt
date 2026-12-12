package com.exikun00.tessh.ui.hosts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.model.HostStatus
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.HostType
import com.exikun00.tessh.domain.model.HostWithRuntimeState
import com.exikun00.tessh.ui.components.TesshBadge
import com.exikun00.tessh.ui.components.TesshCard
import com.exikun00.tessh.ui.components.TesshCrimsonTintedButton
import com.exikun00.tessh.ui.components.TesshIconSquareButton
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.TesshPrimaryButton
import com.exikun00.tessh.ui.components.TesshRouteChip
import com.exikun00.tessh.ui.components.TesshStatusDot
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandDim
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.TesshMonoStyles
import java.util.Locale

@Composable
internal fun HostCard(
    item: HostWithRuntimeState,
    isCompact: Boolean,
    isPowering: Boolean,
    isConnecting: Boolean,
    onEdit: () -> Unit,
    onSelectRoute: (Int) -> Unit,
    onConnectSsh: () -> Unit,
    onConnectViewer: () -> Unit,
    onPowerOn: () -> Unit,
    modifier: Modifier = Modifier
) {
    val config = item.config
    val endpoint = item.resolvedEndpoint
    val isOnline = item.status == HostStatus.ONLINE
    val isBooting = item.status == HostStatus.BOOTING || isPowering

    val addressDisplay = buildString {
        append(config.sshUser)
        append('@')
        append(endpoint.ip)
        if (endpoint.sshPort != 22) {
            append(':')
            append(endpoint.sshPort)
        }
    }

    TesshCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp)
    ) {
        // Top Header Row: Status Icon Box + Name/Dot/Address + Badge & Edit Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HostStatusIconBox(
                hostType = config.hostType,
                isOnline = isOnline
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        text = config.name,
                        modifier = Modifier.weight(1f, fill = false),
                        color = BrandCream,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TesshStatusDot(online = isOnline, size = 8.dp)
                }

                Text(
                    text = addressDisplay,
                    color = BrandMuted,
                    style = TesshMonoStyles.address,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TesshBadge(
                    text = config.hostType.label,
                    highlighted = false,
                    monospace = false
                )
                TesshIconSquareButton(
                    icon = Icons.Rounded.Edit,
                    contentDescription = "Editar ${config.name}",
                    onClick = onEdit,
                    size = 38.dp,
                    cornerRadius = 11.dp
                )
            }
        }

        // Routes Row (always visible with Principal + any Alternative Addresses for uniform card height)
        Spacer(modifier = Modifier.height(12.dp))
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "principal") {
                TesshRouteChip(
                    label = "Principal",
                    selected = config.activeAddressIndex == -1,
                    onClick = { onSelectRoute(-1) }
                )
            }
            itemsIndexed(
                items = config.alternativeAddresses,
                key = { index, alt -> "${alt.id}_$index" }
            ) { index, alt ->
                TesshRouteChip(
                    label = alt.label.ifBlank { "Ruta ${index + 1}" },
                    selected = config.activeAddressIndex == index,
                    onClick = { onSelectRoute(index) }
                )
            }
        }

        // Metadata Block
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(
            thickness = 1.dp,
            color = BrandBorder.copy(alpha = 0.60f)
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = config.osLabel.ifBlank { config.hostType.label },
                modifier = Modifier.weight(1f),
                color = BrandMuted,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            val telemetryText = formatHostTelemetry(
                status = item.status,
                telemetry = item.telemetry,
                isPowering = isPowering
            )
            Text(
                text = telemetryText,
                color = if (isOnline && item.telemetry.hasMetrics) BrandCream else BrandDim,
                style = TesshMonoStyles.telemetry,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Viewer:",
                color = BrandDim,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
            Text(
                text = if (endpoint.hasViewerUri) endpoint.viewerUri else "no disponible",
                modifier = Modifier.weight(1f),
                color = if (endpoint.hasViewerUri) BrandMuted else BrandDim,
                style = TesshMonoStyles.uri,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Action Buttons Row
        Spacer(modifier = Modifier.height(14.dp))
        if (isOnline) {
            if (endpoint.hasViewerUri) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TesshNeutralButton(
                        text = if (isCompact) "SSH" else "Terminal SSH",
                        onClick = onConnectSsh,
                        modifier = Modifier.weight(1f),
                        isLoading = isConnecting,
                        pillShape = false,
                        leadingIcon = Icons.Rounded.Terminal
                    )
                    TesshPrimaryButton(
                        text = "Remote Viewer",
                        onClick = onConnectViewer,
                        modifier = Modifier.weight(1f),
                        isLoading = isConnecting,
                        pillShape = false,
                        leadingIcon = Icons.Rounded.DesktopWindows
                    )
                }
            } else {
                TesshNeutralButton(
                    text = "Terminal SSH",
                    onClick = onConnectSsh,
                    modifier = Modifier.fillMaxWidth(),
                    isLoading = isConnecting,
                    pillShape = false,
                    leadingIcon = Icons.Rounded.Terminal
                )
            }
        } else {
            val powerLabel = when {
                isBooting -> "Encendiendo equipo..."
                config.hostType.isPhysical -> "Encender vía Wake-on-LAN"
                else -> "Encender vía ${config.parentHostOrMac.ifBlank { "Hipervisor" }}"
            }
            TesshCrimsonTintedButton(
                text = powerLabel,
                onClick = onPowerOn,
                modifier = Modifier.fillMaxWidth(),
                isLoading = isBooting,
                pillShape = false,
                leadingIcon = Icons.Rounded.PowerSettingsNew
            )
        }
    }
}

@Composable
private fun HostStatusIconBox(
    hostType: HostType,
    isOnline: Boolean
) {
    val containerColor = if (isOnline) BrandCrimsonBg else BrandBg
    val borderColor = if (isOnline) BrandPrimary.copy(alpha = 0.40f) else BrandBorder
    val iconTint = if (isOnline) BrandPrimary else BrandDim

    Surface(
        modifier = Modifier.size(44.dp),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = hostTypeIcon(hostType),
                contentDescription = null,
                modifier = Modifier.size(21.dp),
                tint = iconTint
            )
        }
    }
}

private fun hostTypeIcon(hostType: HostType): ImageVector = when (hostType) {
    HostType.PHYSICAL_SERVER -> Icons.Rounded.Dns
    HostType.WORKSTATION -> Icons.Rounded.Computer
    HostType.QEMU_KVM,
    HostType.PROXMOX_VE,
    HostType.LXC_CONTAINER,
    HostType.QEMU_SPICE -> Icons.Rounded.Memory
}

private fun formatHostTelemetry(
    status: HostStatus,
    telemetry: HostTelemetry,
    isPowering: Boolean
): String {
    if (isPowering || status == HostStatus.BOOTING) return "Encendiendo..."
    if (status != HostStatus.ONLINE) return "Apagado"
    if (!telemetry.hasMetrics) return "En línea"

    val parts = buildList {
        telemetry.cpuPercent?.let { cpu ->
            add("CPU $cpu%")
        }
        if (telemetry.ramUsedGb != null && telemetry.ramTotalGb != null) {
            val used = formatGb(telemetry.ramUsedGb)
            val total = formatGb(telemetry.ramTotalGb)
            add("RAM $used / $total GB")
        }
    }
    return parts.joinToString(" • ").ifBlank { "En línea" }
}

private fun formatGb(value: Double): String {
    val rounded = String.format(Locale.US, "%.1f", value)
    return if (rounded.endsWith(".0")) rounded.dropLast(2) else rounded
}
