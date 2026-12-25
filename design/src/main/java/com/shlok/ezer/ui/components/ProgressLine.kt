package com.shlok.ezer.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme

/** How far something is, from 0 to 1. It glides to the next value and starts on the side where reading starts. */
@Composable
fun ProgressLine(part: Float, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val to = part.coerceIn(0f, 1f)
    val shown by animateFloatAsState(to, if (EzerTheme.reduceMotion) snap() else tween(EzerMotion.PAGE_MS, easing = EzerMotion.Decelerate), label = "progress")
    Spacer(
        modifier.fillMaxWidth().height(6.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo(to, 0f..1f) }.drawBehind {
            val round = CornerRadius(size.height / 2)
            drawRoundRect(c.fill, cornerRadius = round)
            val width = size.width * shown
            if (width > 0f) drawRoundRect(
                c.accent, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f, 0f), Size(width.coerceAtLeast(size.height), size.height), round,
            )
        },
    )
}
