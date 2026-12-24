package com.shlok.ezer.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Sizes that follow the window: a small phone, a large one, a fold, split screen and a tablet each get their own. */
@Immutable
data class EzerDims(
    /** The one left and right edge of a page. Titles, icons, text and buttons all start here. */
    val margin: Dp,
    /** Space above a new group. */
    val sectionGap: Dp,
    val rowMin: Dp,
    val pageTitle: TextUnit,
    /** Text and rows get no wider than this, so a line stays readable on a tablet. */
    val contentMax: Dp,
    /** False in a low window, such as a phone on its side: there the title goes into the bar. */
    val largeTitle: Boolean,
)

/** [width] and [height] of the window in dp. */
fun ezerDims(width: Float, height: Float, fontScale: Float = 1f): EzerDims {
    val low = height < 480f
    val title = (26f + (width - 320f) / 280f * 8f).coerceIn(26f, 34f)
    return EzerDims(
        margin = ((width * 0.05f / 2f).roundToInt() * 2).coerceIn(16, 32).dp,
        sectionGap = (height * 0.03f).roundToInt().coerceIn(14, 28).dp,
        rowMin = if (low) 48.dp else 56.dp,
        // Large text makes everything grow, but a title that is already large may grow less.
        pageTitle = (title / fontScale.coerceIn(1f, 2f).let { 1f + (it - 1f) * 0.6f }).roundToInt().sp,
        contentMax = 680.dp,
        largeTitle = !low,
    )
}

val LocalEzerDims = compositionLocalOf { ezerDims(360f, 800f) }

/** Left and right padding of a row: the page margin on a page, less inside a card or sheet. */
val LocalRowInset = compositionLocalOf { 16.dp }

/** The margin of the page around this content, or null in a sheet, dialog or card, where rows cannot reach the screen edge. */
val LocalPageMargin = compositionLocalOf<Dp?> { null }

/** True for the rows of a group that lies on the page itself. */
internal val LocalFlatGroup = compositionLocalOf { false }

@Composable
internal fun rememberDims(): EzerDims {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return remember(size, density) {
        if (size.width <= 0 || size.height <= 0) ezerDims(360f, 800f, density.fontScale)
        else ezerDims(size.width / density.density, size.height / density.density, density.fontScale)
    }
}
