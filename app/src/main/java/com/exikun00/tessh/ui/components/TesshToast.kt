package com.exikun00.tessh.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.BrandSurface
import com.exikun00.tessh.ui.theme.InterFontFamily
import kotlinx.coroutines.delay

/**
 * Pure floating toast pill: `BrandSurface` background, `1.dp` `BrandPrimary` (60% alpha) border,
 * `8.dp` `BrandPrimary` indicator dot, and `BrandCream` text.
 */
@Composable
fun TesshToastPill(
    message: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.widthIn(max = 420.dp),
        shape = CircleShape,
        color = BrandSurface,
        contentColor = BrandCream,
        border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.60f)),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(BrandPrimary)
            )
            Text(
                text = message,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Positioned floating toast overlay that respects `WindowInsets.navigationBars` + `WindowInsets.ime`
 * and accepts [bottomOffset] so it clears bottom navigation bars, SSH extra-key rows, and the
 * Remote Viewer mouse bar without obscuring interactive controls.
 */
@Composable
fun TesshToastHost(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    durationMillis: Long = 2400L,
    bottomOffset: Dp = 0.dp
) {
    var displayedMessage by remember { mutableStateOf(message.orEmpty()) }
    if (!message.isNullOrBlank()) {
        displayedMessage = message
    }

    LaunchedEffect(message) {
        if (!message.isNullOrBlank()) {
            delay(durationMillis)
            onDismiss()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(start = 16.dp, end = 16.dp, bottom = bottomOffset + 14.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = !message.isNullOrBlank(),
            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 })
        ) {
            TesshToastPill(message = displayedMessage)
        }
    }
}
