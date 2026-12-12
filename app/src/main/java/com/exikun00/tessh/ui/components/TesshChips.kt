package com.exikun00.tessh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandDim
import com.exikun00.tessh.ui.theme.BrandElevated
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily

/**
 * Pill filter chip (`CircleShape`).
 * Active style defaults to solid `BrandPrimary` fill (as in Equipos filters: Todas, En línea, etc.),
 * or optional `BrandCrimsonBg` + `BrandPrimary` border when [useCrimsonTintWhenSelected] is true.
 */
@Composable
fun TesshFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    useCrimsonTintWhenSelected: Boolean = false
) {
    val containerColor = when {
        selected && useCrimsonTintWhenSelected -> BrandCrimsonBg
        selected -> BrandPrimary
        else -> BrandElevated
    }
    val border = when {
        selected && useCrimsonTintWhenSelected -> BorderStroke(1.dp, BrandPrimary)
        selected -> null
        else -> BorderStroke(1.dp, BrandBorder)
    }

    Surface(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 38.dp),
        shape = CircleShape,
        color = containerColor,
        contentColor = BrandCream,
        border = border
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Alternative route chip (`8.dp` radius):
 * Active -> `BrandCrimsonBg` + `BrandPrimary` border + `BrandCream` SemiBold text.
 * Inactive -> `BrandElevated` + `BrandBorder` + `BrandMuted` Medium text.
 */
@Composable
fun TesshRouteChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (selected) BrandCrimsonBg else BrandElevated
    val borderColor = if (selected) BrandPrimary.copy(alpha = 0.65f) else BrandBorder
    val textColor = if (selected) BrandCream else BrandMuted

    Surface(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 32.dp),
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = textColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = textColor,
                fontFamily = InterFontFamily,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Technical badge (`8.dp` radius) for hypervisor types, SSH algorithms (`Ed25519`),
 * session counters, and status pills.
 */
@Composable
fun TesshBadge(
    text: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    monospace: Boolean = true
) {
    val containerColor = if (highlighted) BrandCrimsonBg else BrandElevated
    val borderColor = if (highlighted) BrandPrimary.copy(alpha = 0.45f) else BrandBorder
    val textColor = if (highlighted) BrandPrimary else BrandMuted

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = textColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            color = textColor,
            fontFamily = if (monospace) JetBrainsMonoFontFamily else InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            lineHeight = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Simple online/offline indicator dot (`BrandPrimary` when online, `BrandDim` when offline).
 */
@Composable
fun TesshStatusDot(
    online: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (online) BrandPrimary else BrandDim)
    )
}
