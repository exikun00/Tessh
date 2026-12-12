package com.exikun00.tessh.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Strict dark-only 10-token color palette for TESSH.
 * Do not introduce external colors or accents outside these tokens.
 */
val BrandBg = Color(0xFF0D0C0C)
val BrandSurface = Color(0xFF161515)
val BrandElevated = Color(0xFF1F1D1E)
val BrandBorder = Color(0xFF2B2829)
val BrandPrimary = Color(0xFFE61E4D)
val BrandAccent = Color(0xFFC4163F)
val BrandCrimsonBg = Color(0xFF261217)
val BrandCream = Color(0xFFEAE4DC)
val BrandMuted = Color(0xFF9A9491)
val BrandDim = Color(0xFF66615F)

@Immutable
data class TesshColors(
    val bg: Color = BrandBg,
    val surface: Color = BrandSurface,
    val elevated: Color = BrandElevated,
    val border: Color = BrandBorder,
    val primary: Color = BrandPrimary,
    val accent: Color = BrandAccent,
    val crimsonBg: Color = BrandCrimsonBg,
    val cream: Color = BrandCream,
    val muted: Color = BrandMuted,
    val dim: Color = BrandDim
)

val DefaultTesshColors = TesshColors()
