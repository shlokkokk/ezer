package com.shlok.ezer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val RowGap = 14.dp
internal val RowPad = 11.dp

/** Below its title a value starts where the title does, and the arrow stays at the end. Next to the title there is nothing to spread. */
internal object RowEnds : Arrangement.Horizontal by Arrangement.SpaceBetween {
    override val spacing = RowGap
}

private const val TrailingMaxFraction = 0.52f

/** From this text size on, a long value goes below the title of its row. */
internal const val LARGE_TEXT = 1.3f

/** The title keeps space below itself, which the value under it uses in part. */
private val STACK_LIFT = 8.dp

/** What stands at the end counts as words, and not as a switch or an arrow, from this part of the row on. */
private const val WORDS_FROM = 0.25f

/** Where the arrow of a row stands when the value is below the title: in the middle of the whole row, not next to the value. */
internal class RowArrow {
    var width = 0
    val up = mutableIntStateOf(0)
}

internal val LocalRowArrow = staticCompositionLocalOf<RowArrow?> { null }

/** The title and what is written under it, as one block. */
private class RowTexts(val title: Placeable, val below: Placeable) {
    val width = maxOf(title.width, below.width)
    val height = title.height + below.height
    fun Placeable.PlacementScope.place(x: Int, y: Int) { title.placeRelative(x, y); below.placeRelative(x, y + title.height) }
}

@Composable
internal fun RowSlots(
    modifier: Modifier,
    arrow: RowArrow,
    icon: @Composable () -> Unit,
    title: @Composable () -> Unit,
    below: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Layout(contents = listOf(icon, title, below, trailing), modifier = modifier) { (iconM, titleM, belowM, trailM), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gapPx = RowGap.roundToPx()
        val iconP = iconM.firstOrNull()?.measure(loose)
        val iconW = iconP?.width ?: 0
        val titleItem = titleM.first()
        val belowItem = belowM.first()
        val trailItem = trailM.firstOrNull()
        val trailP: Placeable?
        val texts: RowTexts
        if (constraints.hasBoundedWidth) {
            val avail = (constraints.maxWidth - iconW).coerceAtLeast(0)
            val trailNeed = trailItem?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
            val gapW = if (trailNeed > 0) gapPx else 0
            val titleLine = titleItem.maxIntrinsicWidth(Constraints.Infinity)
            val titleNeed = maxOf(titleLine, belowItem.maxIntrinsicWidth(Constraints.Infinity))
            val cap = ((avail * TrailingMaxFraction).roundToInt() - gapW).coerceAtLeast(0)
            val spare = (avail - gapW - titleNeed).coerceAtLeast(0)
            val trailW = trailNeed.coerceAtMost(maxOf(cap, spare))
            // With large text a value next to the title would be cut off, so it goes below.
            val cutOff = fontScale >= LARGE_TEXT && trailNeed > trailW
            // A title that has room on one line is never broken in two by the value beside it.
            val breaksTitle = trailNeed > avail * WORDS_FROM && titleLine <= avail && titleLine > avail - gapW - trailW
            if (cutOff || breaksTitle) {
                val full = loose.copy(minWidth = avail, maxWidth = avail)
                arrow.width = 0
                val bottom = trailItem!!.measure(full)
                val besideArrow = avail - arrow.width - gapPx
                // A title that needs the whole line gets it, and then the arrow stays with the value.
                val centred = arrow.width > 0 && besideArrow > 0 && titleLine !in besideArrow + 1..avail
                val beside = if (centred) loose.copy(minWidth = besideArrow, maxWidth = besideArrow) else full
                val top = RowTexts(titleItem.measure(beside), belowItem.measure(beside))
                val lift = STACK_LIFT.roundToPx()
                val h = (top.height + bottom.height).coerceIn(constraints.minHeight, constraints.maxHeight)
                return@Layout layout(constraints.maxWidth, h) {
                    arrow.up.intValue = if (centred) top.height - lift + bottom.height / 2 - h / 2 else 0
                    iconP?.placeRelative(0, (h - iconP.height) / 2)
                    with(top) { place(iconW, 0) }
                    bottom.placeRelative(iconW, top.height - lift)
                }
            }
            trailP = trailItem?.measure(loose.copy(maxWidth = trailW))
            val used = (trailP?.width ?: 0).let { if (it > 0) it + gapPx else 0 }
            val titleW = (avail - used).coerceAtLeast(0)
            val beside = loose.copy(minWidth = titleW, maxWidth = titleW)
            texts = RowTexts(titleItem.measure(beside), belowItem.measure(beside))
        } else {
            trailP = trailItem?.measure(loose)
            texts = RowTexts(titleItem.measure(loose), belowItem.measure(loose))
        }
        val trailW = trailP?.width ?: 0
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth
        else iconW + texts.width + if (trailW > 0) trailW + gapPx else 0
        val h = maxOf(iconP?.height ?: 0, texts.height, trailP?.height ?: 0)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) {
            arrow.up.intValue = 0
            fun place(p: Placeable?, x: Int) = p?.placeRelative(x, (h - p.height) / 2)
            place(iconP, 0)
            with(texts) { place(iconW, (h - height) / 2) }
            place(trailP, w - trailW)
        }
    }
}
