package com.exikun00.tessh.ui.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.model.StickyModifiers
import com.exikun00.tessh.domain.model.TerminalKey
import com.exikun00.tessh.ui.components.TesshMonochromeKey
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandSurface

private sealed interface ExtraKeySpec {
    val label: String
    val contentDescription: String

    data class Sticky(
        override val label: String,
        override val contentDescription: String,
        val kind: StickyKind
    ) : ExtraKeySpec

    data class Action(
        override val label: String,
        override val contentDescription: String,
        val key: TerminalKey
    ) : ExtraKeySpec
}

private enum class StickyKind {
    SHIFT,
    CTRL,
    ALT
}

private val EXTRA_KEYS_14: List<ExtraKeySpec> = listOf(
    ExtraKeySpec.Action("ESC", "Escape", TerminalKey.ESC),
    ExtraKeySpec.Action("TAB", "Tab", TerminalKey.TAB),
    ExtraKeySpec.Sticky("SHFT", "Shift", StickyKind.SHIFT),
    ExtraKeySpec.Sticky("CTRL", "Control", StickyKind.CTRL),
    ExtraKeySpec.Sticky("ALT", "Alt", StickyKind.ALT),
    ExtraKeySpec.Action("^C", "Control C", TerminalKey.CTRL_C),
    ExtraKeySpec.Action("|", "Tubería", TerminalKey.PIPE),
    ExtraKeySpec.Action("/", "Barra", TerminalKey.SLASH),
    ExtraKeySpec.Action("~", "Virgulilla", TerminalKey.TILDE),
    ExtraKeySpec.Action("-", "Guion", TerminalKey.DASH),
    ExtraKeySpec.Action("←", "Flecha izquierda", TerminalKey.ARROW_LEFT),
    ExtraKeySpec.Action("↑", "Flecha arriba", TerminalKey.ARROW_UP),
    ExtraKeySpec.Action("↓", "Flecha abajo", TerminalKey.ARROW_DOWN),
    ExtraKeySpec.Action("→", "Flecha derecha", TerminalKey.ARROW_RIGHT)
)

/**
 * Strictly monochrome extra-keys bar for the SSH Terminal:
 * - `Expanded` (landscape tablet >= 840dp): true 1x14 single row.
 * - `Compact` (phone) & `Medium` (portrait tablet): 2x7 grid.
 * Sticky modifiers (`SHFT`, `CTRL`, `ALT`) cleanly invert to `BrandCream` bg + `BrandBg` text.
 */
@Composable
fun TerminalExtraKeysBar(
    widthSizeClass: WindowWidthSizeClass,
    stickyModifiers: StickyModifiers,
    hapticEnabled: Boolean,
    enabled: Boolean,
    onToggleShift: () -> Unit,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onKeyPress: (TerminalKey) -> Unit,
    modifier: Modifier = Modifier
) {
    val isSingleRow = widthSizeClass == WindowWidthSizeClass.Expanded

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = BrandSurface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 1.dp, color = BrandBorder)
            if (isSingleRow) {
                ExtraKeysRow(
                    keys = EXTRA_KEYS_14,
                    stickyModifiers = stickyModifiers,
                    hapticEnabled = hapticEnabled,
                    enabled = enabled,
                    compact = true,
                    onToggleShift = onToggleShift,
                    onToggleCtrl = onToggleCtrl,
                    onToggleAlt = onToggleAlt,
                    onKeyPress = onKeyPress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExtraKeysRow(
                        keys = EXTRA_KEYS_14.subList(0, 7),
                        stickyModifiers = stickyModifiers,
                        hapticEnabled = hapticEnabled,
                        enabled = enabled,
                        compact = false,
                        onToggleShift = onToggleShift,
                        onToggleCtrl = onToggleCtrl,
                        onToggleAlt = onToggleAlt,
                        onKeyPress = onKeyPress,
                        modifier = Modifier.fillMaxWidth()
                    )
                    ExtraKeysRow(
                        keys = EXTRA_KEYS_14.subList(7, 14),
                        stickyModifiers = stickyModifiers,
                        hapticEnabled = hapticEnabled,
                        enabled = enabled,
                        compact = false,
                        onToggleShift = onToggleShift,
                        onToggleCtrl = onToggleCtrl,
                        onToggleAlt = onToggleAlt,
                        onKeyPress = onKeyPress,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun ExtraKeysRow(
    keys: List<ExtraKeySpec>,
    stickyModifiers: StickyModifiers,
    hapticEnabled: Boolean,
    enabled: Boolean,
    compact: Boolean,
    onToggleShift: () -> Unit,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onKeyPress: (TerminalKey) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)
    ) {
        for (spec in keys) {
            val isStickyActive = when (spec) {
                is ExtraKeySpec.Sticky -> when (spec.kind) {
                    StickyKind.SHIFT -> stickyModifiers.shift
                    StickyKind.CTRL -> stickyModifiers.ctrl
                    StickyKind.ALT -> stickyModifiers.alt
                }
                is ExtraKeySpec.Action -> false
            }

            TesshMonochromeKey(
                label = spec.label,
                onClick = {
                    when (spec) {
                        is ExtraKeySpec.Sticky -> when (spec.kind) {
                            StickyKind.SHIFT -> onToggleShift()
                            StickyKind.CTRL -> onToggleCtrl()
                            StickyKind.ALT -> onToggleAlt()
                        }
                        is ExtraKeySpec.Action -> onKeyPress(spec.key)
                    }
                },
                modifier = Modifier.weight(1f),
                isStickyActive = isStickyActive,
                hapticEnabled = hapticEnabled,
                enabled = enabled,
                minHeight = if (compact) 42.dp else 40.dp,
                cornerRadius = if (compact) 10.dp else 10.dp,
                fontSize = if (compact) 10.sp else 11.sp,
                contentDescription = spec.contentDescription
            )
        }
    }
}
