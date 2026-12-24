package com.shlok.ezer.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme

/**
 * The check mark for something that has just worked out: it is drawn like with a pen, once. For a state that was already so
 * when the page opened, a choice in a list for example, use `EzerIcons.Check`, or pass [draws] false.
 */
@Composable
fun DrawnCheck(tint: Color, modifier: Modifier = Modifier, draws: Boolean = true) {
    val reduce = EzerTheme.reduceMotion
    // Turning the phone does not draw it again.
    var drawn by rememberSaveable { mutableStateOf(!draws) }
    val pen = remember { Animatable(if (drawn || reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (pen.value < 1f) pen.animateTo(1f, EzerMotion.standard(reduce))
        drawn = true
    }
    val whole = remember { Path().apply { moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7.5f) } }
    val measure = remember { PathMeasure().apply { setPath(whole, false) } }
    val part = remember { Path() }
    Canvas(modifier) {
        val at = pen.value
        if (at <= 0f) return@Canvas
        part.rewind()
        measure.getSegment(0f, measure.length * at, part, true)
        scale(size.minDimension / GRID, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(part, tint, style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** True once [done] turned true while this was on the page, false when it was true from the start. */
@Composable
fun justTurned(done: Boolean): Boolean {
    val was = remember { booleanArrayOf(done, false) }
    if (done && !was[0]) was[1] = true
    was[0] = done
    return was[1]
}

/** The same grid as the drawn icons. */
private const val GRID = 24f
