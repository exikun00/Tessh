package com.exikun00.tessh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandSurface
import com.exikun00.tessh.ui.theme.InterFontFamily

/**
 * Centered empty state view: `60.dp` rounded icon container (`BrandSurface` + `BrandBorder`),
 * bold title, concise subtitle, and optional primary / secondary `CircleShape` CTAs.
 */
@Composable
fun TesshEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
    ) {
        Surface(
            modifier = Modifier.size(60.dp),
            shape = RoundedCornerShape(16.dp),
            color = BrandSurface,
            border = BorderStroke(1.dp, BrandBorder)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = BrandMuted
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                modifier = Modifier.widthIn(max = 280.dp),
                color = BrandMuted,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center
            )
        }

        val hasPrimary = !primaryActionLabel.isNullOrBlank() && onPrimaryAction != null
        val hasSecondary = !secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null
        if (hasPrimary || hasSecondary) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasSecondary) {
                    TesshNeutralButton(
                        text = secondaryActionLabel!!,
                        onClick = onSecondaryAction!!,
                        pillShape = true
                    )
                }
                if (hasPrimary) {
                    TesshPrimaryButton(
                        text = primaryActionLabel!!,
                        onClick = onPrimaryAction!!,
                        pillShape = true
                    )
                }
            }
        }
    }
}
