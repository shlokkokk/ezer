package com.shlok.ezer.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme

/**
 * A text with what the search found in it. The found letters stay in full ink while the rest steps back to [color], and a pen
 * line in the accent colour runs along below them. It grows with every letter typed.
 */
@Composable
fun FoundText(
    text: String,
    found: List<IntRange>,
    modifier: Modifier = Modifier,
    style: TextStyle,
    /** Of the text around what was found, and of all of it when nothing was. */
    color: Color,
    maxLines: Int = Int.MAX_VALUE,
    /** Without the line only the ink tells, for a second text next to one that has it. */
    pen: Boolean = true,
) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val shown = remember(text, found, c.ink) {
        buildAnnotatedString {
            append(text)
            for (r in found) addStyle(SpanStyle(color = c.ink, fontWeight = FontWeight.SemiBold), r.first, r.last + 1)
        }
    }
    val letters = found.sumOf { it.last - it.first + 1 }.toFloat()
    val drawn = remember { Animatable(if (reduce) letters else 0f) }
    LaunchedEffect(letters, reduce) { if (reduce) drawn.snapTo(letters) else drawn.animateTo(letters, EzerMotion.arrive()) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val lines = remember(layout, found, pen) { layout?.takeIf { pen && it.layoutInput.text.text == text }?.let { penLines(it, found) }.orEmpty() }
    val path = remember { Path() }
    // The line is drawn by the box, so it may leave the text a little without being cut.
    Box(modifier.drawBehind {
        var left = drawn.value
        for (line in lines) {
            if (left <= 0f) break
            val share = (left / line.letters).coerceAtMost(1f)
            left -= line.letters
            val from = if (line.toLeft) line.at.right else line.at.left
            val to = from + (if (line.toLeft) -1 else 1) * line.at.width * share
            val y = line.at.bottom + PEN_GAP.toPx()
            path.reset()
            path.moveTo(from, y)
            path.quadraticTo((from + to) / 2, y + PEN_SAG.toPx() * share, to, y - PEN_LIFT.toPx() * share)
            drawPath(path, c.accent, style = Stroke(PEN.toPx(), cap = StrokeCap.Round))
        }
    }) {
        Text(shown, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = { layout = it })
    }
}

/** One stroke below found letters that stand together on one line. The bottom of [at] is the line the letters stand on. */
internal data class PenLine(val at: Rect, val letters: Int, val toLeft: Boolean)

internal fun penLines(layout: TextLayoutResult, found: List<IntRange>): List<PenLine> = buildList {
    for (range in found) {
        var box: Rect? = null
        var line = -1
        var letters = 0
        var toLeft = false
        fun close() { box?.let { add(PenLine(it, letters, toLeft)) }; box = null; letters = 0 }
        for (i in range) {
            val on = layout.getLineForOffset(i)
            // Nothing to underline: the space a line ends with, and what lies behind the dots of a cut text.
            if (i >= layout.getLineEnd(on, visibleEnd = true)) continue
            if (on != line) close()
            line = on
            val letter = layout.getBoundingBox(i)
            if (box == null) toLeft = layout.getBidiRunDirection(i) == ResolvedTextDirection.Rtl
            box = Rect(minOf(box?.left ?: letter.left, letter.left), letter.top, maxOf(box?.right ?: letter.right, letter.right), layout.getLineBaseline(on))
            letters++
        }
        close()
    }
}

private val PEN = 2.dp
private val PEN_GAP = 4.dp
private val PEN_SAG = 1.5.dp
private val PEN_LIFT = 1.dp
