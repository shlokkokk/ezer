package com.shlok.ezer.ui.components

import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerMotion
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** While more follows below, the last lines fade out instead of being cut through. Goes before the scroll modifier. */
fun Modifier.softEnd(scroll: ScrollState, height: Dp = 40.dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (scroll.canScrollForward) fadeOut(size.height - height.toPx(), size.height, 1f)
    }

/** While the button that goes to the end is [shown], the lines behind it fade, so it never lies on words. [below] is what lies under it, in pixels. */
@Composable
fun Modifier.fadeBehindButton(shown: Boolean, below: Int, reduceMotion: Boolean = EzerTheme.reduceMotion): Modifier {
    val amount by animateFloatAsState(if (shown) 1f else 0f, EzerMotion.standard(reduceMotion), label = "behind-button")
    if (amount <= 0f) return this
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val end = size.height - below
        fadeOut(end - 72.dp.toPx(), end - 24.dp.toPx(), amount)
    }
}

private fun DrawScope.fadeOut(from: Float, to: Float, amount: Float) {
    val start = from.coerceAtLeast(0f)
    if (to <= start) return
    val rest = Color.Black.copy(alpha = 1f - amount)
    drawRect(Brush.verticalGradient(listOf(Color.Black, rest), startY = start, endY = to), Offset(0f, start), Size(size.width, size.height - start), blendMode = BlendMode.DstIn)
}
