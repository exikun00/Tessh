package com.exikun00.tessh.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

val LocalTesshColors = staticCompositionLocalOf { DefaultTesshColors }

val TesshDarkColorScheme = darkColorScheme(
    primary = BrandPrimary,
    onPrimary = BrandCream,
    primaryContainer = BrandCrimsonBg,
    onPrimaryContainer = BrandCream,
    secondary = BrandElevated,
    onSecondary = BrandCream,
    secondaryContainer = BrandCrimsonBg,
    onSecondaryContainer = BrandPrimary,
    tertiary = BrandAccent,
    onTertiary = BrandCream,
    tertiaryContainer = BrandCrimsonBg,
    onTertiaryContainer = BrandCream,
    background = BrandBg,
    onBackground = BrandCream,
    surface = BrandSurface,
    onSurface = BrandCream,
    surfaceVariant = BrandElevated,
    onSurfaceVariant = BrandMuted,
    surfaceTint = BrandPrimary,
    inverseSurface = BrandCream,
    inverseOnSurface = BrandBg,
    inversePrimary = BrandAccent,
    error = BrandPrimary,
    onError = BrandCream,
    errorContainer = BrandCrimsonBg,
    onErrorContainer = BrandCream,
    outline = BrandBorder,
    outlineVariant = BrandBorder,
    scrim = BrandBg,
    surfaceBright = BrandElevated,
    surfaceDim = BrandBg,
    surfaceContainerLowest = BrandBg,
    surfaceContainerLow = BrandSurface,
    surfaceContainer = BrandSurface,
    surfaceContainerHigh = BrandElevated,
    surfaceContainerHighest = BrandElevated
)

val TesshShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

object TesshTheme {
    val colors: TesshColors
        @Composable
        @ReadOnlyComposable
        get() = LocalTesshColors.current
}

@Composable
fun TesshTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(
        LocalTesshColors provides DefaultTesshColors,
        LocalContentColor provides BrandCream
    ) {
        MaterialTheme(
            colorScheme = TesshDarkColorScheme,
            typography = TesshTypography,
            shapes = TesshShapes,
            content = content
        )
    }
}
