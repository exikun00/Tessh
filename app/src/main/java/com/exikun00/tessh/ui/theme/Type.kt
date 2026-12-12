package com.exikun00.tessh.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font as GoogleFontResource
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.R

/**
 * Downloadable Google Fonts provider with official Play Services certificates for Inter UI text,
 * paired with local system fallbacks for offline / non-GMS devices.
 *
 * JetBrains Mono is bundled directly in `res/font/` so the SSH terminal and technical views
 * always render with guaranteed deterministic monospace metrics regardless of network state
 * or OEM custom system font themes.
 */
private val TesshGoogleFontProvider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs
)

private val InterGoogleFont = GoogleFont("Inter")

private val SansSerifFallbackName = DeviceFontFamilyName("sans-serif")

val InterFontFamily: FontFamily = FontFamily(
    GoogleFontResource(
        googleFont = InterGoogleFont,
        fontProvider = TesshGoogleFontProvider,
        weight = FontWeight.Normal,
        style = FontStyle.Normal
    ),
    GoogleFontResource(
        googleFont = InterGoogleFont,
        fontProvider = TesshGoogleFontProvider,
        weight = FontWeight.Medium,
        style = FontStyle.Normal
    ),
    GoogleFontResource(
        googleFont = InterGoogleFont,
        fontProvider = TesshGoogleFontProvider,
        weight = FontWeight.SemiBold,
        style = FontStyle.Normal
    ),
    GoogleFontResource(
        googleFont = InterGoogleFont,
        fontProvider = TesshGoogleFontProvider,
        weight = FontWeight.Bold,
        style = FontStyle.Normal
    ),
    GoogleFontResource(
        googleFont = InterGoogleFont,
        fontProvider = TesshGoogleFontProvider,
        weight = FontWeight.ExtraBold,
        style = FontStyle.Normal
    ),
    Font(familyName = SansSerifFallbackName, weight = FontWeight.Normal),
    Font(familyName = SansSerifFallbackName, weight = FontWeight.Medium),
    Font(familyName = SansSerifFallbackName, weight = FontWeight.SemiBold),
    Font(familyName = SansSerifFallbackName, weight = FontWeight.Bold),
    Font(familyName = SansSerifFallbackName, weight = FontWeight.ExtraBold)
)

val JetBrainsMonoFontFamily: FontFamily = FontFamily(
    Font(
        resId = R.font.jetbrains_mono_regular,
        weight = FontWeight.Normal,
        style = FontStyle.Normal
    ),
    Font(
        resId = R.font.jetbrains_mono_medium,
        weight = FontWeight.Medium,
        style = FontStyle.Normal
    ),
    Font(
        resId = R.font.jetbrains_mono_semibold,
        weight = FontWeight.SemiBold,
        style = FontStyle.Normal
    ),
    Font(
        resId = R.font.jetbrains_mono_bold,
        weight = FontWeight.Bold,
        style = FontStyle.Normal
    ),
    Font(
        resId = R.font.jetbrains_mono_italic,
        weight = FontWeight.Normal,
        style = FontStyle.Italic
    ),
    Font(
        resId = R.font.jetbrains_mono_bold_italic,
        weight = FontWeight.Bold,
        style = FontStyle.Italic
    )
)

val TesshTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.1).sp
    ),
    titleLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    titleSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodySmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.3.sp
    )
)

/**
 * Shared monospace text styles for terminal console, addresses, URIs, telemetry, keys, and badges.
 */
object TesshMonoStyles {
    fun console(fontSizeSp: Int = 12): TextStyle = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.45f).sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None
        )
    )

    val address = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )

    val uri = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp
    )

    val telemetry = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )

    val fingerprint = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp
    )

    val badge = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp,
        lineHeight = 13.sp
    )

    val extraKey = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 13.sp
    )
}
