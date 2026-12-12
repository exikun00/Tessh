package com.exikun00.tessh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandDim
import com.exikun00.tessh.ui.theme.BrandElevated
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily

/**
 * Strictly monochrome tactile extra key for SSH Terminal (2x7 / 1x14) and Remote Viewer
 * keyboard control ribbons.
 *
 * - Default state: `BrandElevated` background, `1.dp` `BrandBorder`, `BrandCream` monospace text.
 * - Sticky active state (`isStickyActive = true`, e.g. SHFT / CTRL / ALT / WIN):
 *   Explicitly inverts container to `BrandCream` and text to `BrandBg` for crisp contrast.
 * - Supports optional haptic feedback.
 */
@Composable
fun TesshMonochromeKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isStickyActive: Boolean = false,
    hapticEnabled: Boolean = true,
    enabled: Boolean = true,
    minHeight: Dp = 40.dp,
    cornerRadius: Dp = 10.dp,
    fontSize: TextUnit = 11.sp,
    contentDescription: String? = null
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val containerColor = when {
        !enabled -> BrandBg
        isStickyActive -> BrandCream
        isPressed -> BrandBorder
        else -> BrandElevated
    }
    val contentColor = when {
        !enabled -> BrandDim
        isStickyActive -> BrandBg
        else -> BrandCream
    }
    val borderColor = when {
        isStickyActive -> BrandCream
        else -> BrandBorder
    }

    Surface(
        onClick = {
            if (hapticEnabled) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onClick()
        },
        modifier = modifier
            .defaultMinSize(minWidth = 36.dp, minHeight = minHeight)
            .semantics {
                role = Role.Button
                selected = isStickyActive
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            },
        enabled = enabled,
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        interactionSource = interactionSource
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = contentColor,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = if (isStickyActive) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = fontSize,
                lineHeight = fontSize,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        }
    }
}

/**
 * Strictly monochrome mouse/action button for the Remote Viewer bottom 5-button mouse bar
 * and fullscreen immersive 7-action floating dock.
 */
@Composable
fun TesshMonochromeMouseKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    isActive: Boolean = false,
    hapticEnabled: Boolean = true,
    enabled: Boolean = true,
    minHeight: Dp = 44.dp,
    cornerRadius: Dp = 12.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val containerColor = when {
        !enabled -> BrandBg
        isActive -> BrandCream
        isPressed -> BrandBorder
        else -> BrandElevated
    }
    val contentColor = when {
        !enabled -> BrandDim
        isActive -> BrandBg
        else -> BrandCream
    }
    val borderColor = if (isActive) BrandCream else BrandBorder

    Surface(
        onClick = {
            if (hapticEnabled) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onClick()
        },
        modifier = modifier.defaultMinSize(minWidth = 44.dp, minHeight = minHeight),
        enabled = enabled,
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        interactionSource = interactionSource
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = contentColor
                )
            }
            Text(
                text = label,
                color = contentColor,
                fontFamily = InterFontFamily,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
