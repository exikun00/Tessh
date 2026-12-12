package com.exikun00.tessh.ui.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.ui.components.TesshMonochromeKey
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandSurface

private data class RibbonKeySpec(
    val label: String,
    val contentDescription: String,
    val code: RemoteKeyCode,
    val isSticky: Boolean = false
)

private val LEFT_RIBBON_KEYS = listOf(
    RibbonKeySpec("ESC", "Escape", RemoteKeyCode.ESC),
    RibbonKeySpec("TAB", "Tab", RemoteKeyCode.TAB),
    RibbonKeySpec("CTRL", "Control", RemoteKeyCode.CTRL, isSticky = true),
    RibbonKeySpec("SHIFT", "Shift", RemoteKeyCode.SHIFT, isSticky = true),
    RibbonKeySpec("ALT", "Alt", RemoteKeyCode.ALT, isSticky = true),
    RibbonKeySpec("WIN", "Super / Windows", RemoteKeyCode.WIN, isSticky = true)
)

private val RIGHT_RIBBON_KEYS = listOf(
    RibbonKeySpec("←", "Flecha izquierda", RemoteKeyCode.ARROW_LEFT),
    RibbonKeySpec("↑", "Flecha arriba", RemoteKeyCode.ARROW_UP),
    RibbonKeySpec("↓", "Flecha abajo", RemoteKeyCode.ARROW_DOWN),
    RibbonKeySpec("→", "Flecha derecha", RemoteKeyCode.ARROW_RIGHT)
)

/**
 * Strictly monochrome control & arrow ribbon for the Remote Viewer keyboard:
 * `ESC, TAB, CTRL, SHIFT, ALT, WIN | ←, ↑, ↓, →, ✕`
 * Sticky modifiers (`CTRL`, `SHIFT`, `ALT`, `WIN`) invert cleanly to `BrandCream` bg + `BrandBg` text.
 */
@Composable
fun ViewerKeyboardRibbon(
    widthSizeClass: WindowWidthSizeClass,
    activeModifiers: Set<RemoteKeyCode>,
    hapticEnabled: Boolean,
    onSendKey: (RemoteKeyCode) -> Unit,
    onDismissKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
    floatingOverlay: Boolean = false
) {
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact || floatingOverlay
    val containerColor: Color = if (floatingOverlay) {
        BrandSurface.copy(alpha = 0.90f)
    } else {
        BrandSurface
    }

    if (floatingOverlay) {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(16.dp),
            color = containerColor,
            border = BorderStroke(1.dp, BrandBorder),
            shadowElevation = 8.dp
        ) {
            RibbonKeyRow(
                compactScrollable = true,
                activeModifiers = activeModifiers,
                hapticEnabled = hapticEnabled,
                onSendKey = onSendKey,
                onDismissKeyboard = onDismissKeyboard,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            color = containerColor
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                RibbonKeyRow(
                    compactScrollable = isCompact,
                    activeModifiers = activeModifiers,
                    hapticEnabled = hapticEnabled,
                    onSendKey = onSendKey,
                    onDismissKeyboard = onDismissKeyboard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                )
                HorizontalDivider(thickness = 1.dp, color = BrandBorder)
            }
        }
    }
}

@Composable
private fun RibbonKeyRow(
    compactScrollable: Boolean,
    activeModifiers: Set<RemoteKeyCode>,
    hapticEnabled: Boolean,
    onSendKey: (RemoteKeyCode) -> Unit,
    onDismissKeyboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (compactScrollable) {
        Row(
            modifier = modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LEFT_RIBBON_KEYS.forEach { spec ->
                TesshMonochromeKey(
                    label = spec.label,
                    onClick = { onSendKey(spec.code) },
                    isStickyActive = spec.isSticky && spec.code in activeModifiers,
                    hapticEnabled = hapticEnabled,
                    minHeight = 38.dp,
                    cornerRadius = 10.dp,
                    fontSize = 11.sp,
                    contentDescription = spec.contentDescription,
                    modifier = Modifier.width(if (spec.label.length >= 4) 52.dp else 44.dp)
                )
            }

            Spacer(modifier = Modifier.width(4.dp))

            RIGHT_RIBBON_KEYS.forEach { spec ->
                TesshMonochromeKey(
                    label = spec.label,
                    onClick = { onSendKey(spec.code) },
                    isStickyActive = false,
                    hapticEnabled = hapticEnabled,
                    minHeight = 38.dp,
                    cornerRadius = 10.dp,
                    fontSize = 12.sp,
                    contentDescription = spec.contentDescription,
                    modifier = Modifier.width(40.dp)
                )
            }

            TesshMonochromeKey(
                label = "✕",
                onClick = onDismissKeyboard,
                isStickyActive = false,
                hapticEnabled = hapticEnabled,
                minHeight = 38.dp,
                cornerRadius = 10.dp,
                fontSize = 11.sp,
                contentDescription = "Ocultar teclado",
                modifier = Modifier.width(40.dp)
            )
        }
    } else {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LEFT_RIBBON_KEYS.forEach { spec ->
                    TesshMonochromeKey(
                        label = spec.label,
                        onClick = { onSendKey(spec.code) },
                        isStickyActive = spec.isSticky && spec.code in activeModifiers,
                        hapticEnabled = hapticEnabled,
                        minHeight = 38.dp,
                        cornerRadius = 10.dp,
                        fontSize = 11.sp,
                        contentDescription = spec.contentDescription,
                        modifier = Modifier.width(if (spec.label.length >= 4) 56.dp else 48.dp)
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RIGHT_RIBBON_KEYS.forEach { spec ->
                    TesshMonochromeKey(
                        label = spec.label,
                        onClick = { onSendKey(spec.code) },
                        isStickyActive = false,
                        hapticEnabled = hapticEnabled,
                        minHeight = 38.dp,
                        cornerRadius = 10.dp,
                        fontSize = 12.sp,
                        contentDescription = spec.contentDescription,
                        modifier = Modifier.width(42.dp)
                    )
                }
                TesshMonochromeKey(
                    label = "✕",
                    onClick = onDismissKeyboard,
                    isStickyActive = false,
                    hapticEnabled = hapticEnabled,
                    minHeight = 38.dp,
                    cornerRadius = 10.dp,
                    fontSize = 11.sp,
                    contentDescription = "Ocultar teclado",
                    modifier = Modifier.width(42.dp)
                )
            }
        }
    }
}
