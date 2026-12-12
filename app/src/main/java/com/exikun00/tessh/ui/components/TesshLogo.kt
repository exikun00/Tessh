package com.exikun00.tessh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily

/**
 * Square TESSH brand tile used in the phone top header (40.dp, 12.dp radius)
 * and at the top of the NavigationRail (34.dp–48.dp).
 */
@Composable
fun TesshLogoTile(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    cornerRadius: Dp = 12.dp
) {
    val labelFontSize = (size.value * 0.235f).coerceIn(7.5f, 12f).sp
    val underlineWidth = (size.value * 0.44f).dp
    val underlineHeight = if (size >= 44.dp) 2.5.dp else 2.dp
    val underlineGap = if (size >= 44.dp) 3.dp else 2.dp

    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        color = BrandBg,
        border = BorderStroke(1.dp, BrandBorder)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = buildAnnotatedString {
                    withStyle(
                        SpanStyle(
                            color = BrandCream,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    ) {
                        append("TE")
                    }
                    withStyle(
                        SpanStyle(
                            color = BrandPrimary,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    ) {
                        append("SSH")
                    }
                },
                fontSize = labelFontSize,
                lineHeight = labelFontSize,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.height(underlineGap))
            Box(
                modifier = Modifier
                    .width(underlineWidth)
                    .height(underlineHeight)
                    .clip(RoundedCornerShape(1.dp))
                    .background(BrandPrimary)
            )
        }
    }
}

/**
 * Inline TESSH brand wordmark (`TE` in BrandCream and `SSH` in BrandPrimary bold monospace).
 */
@Composable
fun TesshLogoWordmark(
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 15.sp
) {
    Text(
        modifier = modifier,
        text = buildAnnotatedString {
            withStyle(
                SpanStyle(
                    color = BrandCream,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold
                )
            ) {
                append("TE")
            }
            withStyle(
                SpanStyle(
                    color = BrandPrimary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold
                )
            ) {
                append("SSH")
            }
        },
        fontSize = fontSize,
        lineHeight = fontSize,
        letterSpacing = 0.5.sp,
        maxLines = 1,
        softWrap = false
    )
}

/**
 * Full TESSH header lockup combining [TesshLogoTile], [TesshLogoWordmark], and an optional subtitle.
 */
@Composable
fun TesshLogo(
    modifier: Modifier = Modifier,
    subtitle: String? = "Control VM & SSH",
    showTile: Boolean = true,
    tileSize: Dp = 40.dp,
    tileCornerRadius: Dp = 12.dp,
    wordmarkSize: TextUnit = 15.sp
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (showTile) {
            TesshLogoTile(size = tileSize, cornerRadius = tileCornerRadius)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TesshLogoWordmark(fontSize = wordmarkSize)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = BrandMuted,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                )
            }
        }
    }
}
