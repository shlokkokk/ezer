package com.shlok.ezer.capsule.region

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp

internal val MarkInk = Color(0xFFE23B2F)

internal fun DrawScope.drawMark(map: FrameMap, mark: RegionMark) {
    when (mark) {
        is RegionMark.Mosaic -> drawMosaicStroke(map, mark)
        is RegionMark.Box -> drawBoxMark(map, mark.rect)
        is RegionMark.Oval -> drawOvalMark(map, mark.rect)
        is RegionMark.Smear -> drawSmear(map, mark)
        is RegionMark.Arrow -> drawArrow(map, mark)
        is RegionMark.Label -> drawLabel(map, mark, selected = false, editing = false)
    }
}

internal fun DrawScope.drawShapeHandles(map: FrameMap, flow: RegionFlow) {
    val index = flow.model.selected ?: return
    val mark = flow.model.marks.getOrNull(index) ?: return
    val points = when (mark) {
        is RegionMark.Box -> handlePoints(map.viewRectOf(mark.rect))
        is RegionMark.Oval -> handlePoints(map.viewRectOf(mark.rect))
        is RegionMark.Arrow -> {
            val start = map.bitmapToView(mark.x1, mark.y1)
            val end = map.bitmapToView(mark.x2, mark.y2)
            listOf(start, end)
        }
        is RegionMark.Label -> {
            val view = map.viewRectOf(mark.bounds)
            handlePoints(view).forEach { (x, y) -> drawAnchor(x, y) }
            drawMoveGrip(view)
            return
        }
        else -> return
    }
    points.forEach { (x, y) -> drawAnchor(x, y) }
}

private fun DrawScope.drawAnchor(x: Float, y: Float) {
    drawCircle(Color.White, 7.dp.toPx(), Offset(x, y))
    drawCircle(Color(0xFF222222), 7.dp.toPx(), Offset(x, y), style = Stroke(width = 1.5.dp.toPx()))
}

private fun DrawScope.drawMoveGrip(view: ViewRect) {
    val (gx, gy) = labelGrip(view, 28.dp.toPx())
    val barW = 28.dp.toPx()
    val barH = 8.dp.toPx()
    drawRoundRect(
        Color.White,
        topLeft = Offset(gx - barW / 2f, gy - barH / 2f),
        size = Size(barW, barH),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(barH / 2f),
    )
    val stemEnd = view.t - 12.dp.toPx()
    if (stemEnd > gy + barH / 2f) {
        drawLine(Color.White.copy(alpha = 0.85f), Offset(gx, gy + barH / 2f), Offset(gx, stemEnd), strokeWidth = 2.dp.toPx())
    }
}

private fun handlePoints(view: ViewRect): List<Pair<Float, Float>> {
    val cx = (view.l + view.r) / 2f
    val cy = (view.t + view.b) / 2f
    return listOf(
        view.l to view.t, cx to view.t, view.r to view.t,
        view.r to cy, view.r to view.b, cx to view.b, view.l to view.b, view.l to cy,
    )
}

internal fun DrawScope.drawSelection(view: ViewRect, handles: Boolean, alpha: Float) {
    if (alpha <= 0f) return
    val color = Color.White.copy(alpha = alpha)
    drawRect(
        color,
        topLeft = Offset(view.l, view.t),
        size = Size(view.r - view.l, view.b - view.t),
        style = Stroke(width = 2.dp.toPx()),
    )
    val arm = 16.dp.toPx()
    val thick = 4.dp.toPx()
    fun leg(x1: Float, y1: Float, x2: Float, y2: Float) {
        drawLine(color, Offset(x1, y1), Offset(x2, y2), thick, StrokeCap.Square)
    }
    leg(view.l, view.t, view.l + arm, view.t)
    leg(view.l, view.t, view.l, view.t + arm)
    leg(view.r, view.t, view.r - arm, view.t)
    leg(view.r, view.t, view.r, view.t + arm)
    leg(view.l, view.b, view.l + arm, view.b)
    leg(view.l, view.b, view.l, view.b - arm)
    leg(view.r, view.b, view.r - arm, view.b)
    leg(view.r, view.b, view.r, view.b - arm)
    if (!handles) return
    val bar = 22.dp.toPx()
    val weight = 4.dp.toPx()
    val cx = (view.l + view.r) / 2f
    val cy = (view.t + view.b) / 2f
    if (view.r - view.l > bar * 2) {
        drawRect(color, Offset(cx - bar / 2f, view.t - weight / 2f), Size(bar, weight))
        drawRect(color, Offset(cx - bar / 2f, view.b - weight / 2f), Size(bar, weight))
    }
    if (view.b - view.t > bar * 2) {
        drawRect(color, Offset(view.l - weight / 2f, cy - bar / 2f), Size(weight, bar))
        drawRect(color, Offset(view.r - weight / 2f, cy - bar / 2f), Size(weight, bar))
    }
}

internal fun DrawScope.drawMosaicStroke(map: FrameMap, mark: RegionMark.Mosaic) {
    if (mark.points.isEmpty()) return
    if (mark.points.size == 1) {
        val (x, y) = mark.points[0]
        val (vx, vy) = map.bitmapToView(x, y)
        val radius = (mark.radius * map.scale).coerceAtLeast(2.dp.toPx())
        drawCircle(Color(0xFF8A8A8A), radius, Offset(vx, vy))
        return
    }
    val path = Path()
    mark.points.forEachIndexed { index, (x, y) ->
        val (vx, vy) = map.bitmapToView(x, y)
        if (index == 0) path.moveTo(vx, vy) else path.lineTo(vx, vy)
    }
    val width = (mark.radius * 2f * map.scale).coerceAtLeast(4.dp.toPx())
    drawPath(path, Color(0xFF8A8A8A), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, Color(0xFFBDBDBD), style = Stroke(width * 0.55f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

internal fun DrawScope.drawBoxMark(map: FrameMap, rect: PxRect) {
    val view = map.viewRectOf(rect)
    val topLeft = Offset(view.l, view.t)
    val size = Size(view.r - view.l, view.b - view.t)
    drawRect(MarkInk, topLeft, size, style = Stroke(width = 3.dp.toPx()))
}

internal fun DrawScope.drawOvalMark(map: FrameMap, rect: PxRect) {
    val view = map.viewRectOf(rect)
    drawOval(MarkInk, Offset(view.l, view.t), Size(view.r - view.l, view.b - view.t), style = Stroke(width = 3.dp.toPx()))
}

internal fun DrawScope.drawSmear(map: FrameMap, smear: RegionMark.Smear) {
    if (smear.points.isEmpty()) return
    val path = Path()
    smear.points.forEachIndexed { index, (x, y) ->
        val (vx, vy) = map.bitmapToView(x, y)
        if (index == 0) path.moveTo(vx, vy) else path.lineTo(vx, vy)
    }
    val width = (smear.radius * 2f * map.scale).coerceAtLeast(6.dp.toPx())
    val style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(path, Color(SMEAR_INK), style = style)
}

internal fun DrawScope.drawEditorMark(map: FrameMap, mark: RegionMark, index: Int, flow: RegionFlow) {
    when (mark) {
        is RegionMark.Mosaic -> Unit
        is RegionMark.Box -> drawBoxMark(map, mark.rect)
        is RegionMark.Oval -> drawOvalMark(map, mark.rect)
        is RegionMark.Smear -> drawSmear(map, mark)
        is RegionMark.Arrow -> drawArrow(map, mark)
        is RegionMark.Label -> drawLabel(
            map, mark,
            selected = flow.model.selected == index,
            editing = flow.model.editing == index,
        )
    }
}

private fun DrawScope.drawLabel(map: FrameMap, label: RegionMark.Label, selected: Boolean, editing: Boolean) {
    val view = map.viewRectOf(label.bounds)
    if (selected) {
        drawRect(
            Color.Black.copy(alpha = 0.45f),
            topLeft = Offset(view.l, view.t),
            size = Size(view.width, view.height),
        )
    }
    val placeholder = label.text.isEmpty()
    val shown = if (placeholder) {
        if (editing || selected) RegionCopy.textHint else ""
    } else label.text
    if (shown.isEmpty() && !editing) return
    val font = (labelFontPx(label) * map.scale).coerceAtLeast(1f)
    val runs = layoutLabel(shown, labelFontPx(label), label.bounds)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textSize = font
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textAlign = android.graphics.Paint.Align.LEFT
    }
    val canvas = drawContext.canvas.nativeCanvas
    val checkpoint = canvas.save()
    canvas.clipRect(view.l, view.t, view.r, view.b)
    if (placeholder) {
        paint.style = android.graphics.Paint.Style.FILL
        paint.color = android.graphics.Color.argb(150, 255, 255, 255)
        runs.forEach { run ->
            val (x, y) = map.bitmapToView(run.x, run.baseline)
            canvas.drawText(run.text, x, y, paint)
        }
    } else {
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = (font / 8f).coerceAtLeast(2f)
        paint.color = android.graphics.Color.BLACK
        runs.forEach { run ->
            val (x, y) = map.bitmapToView(run.x, run.baseline)
            canvas.drawText(run.text, x, y, paint)
        }
        paint.style = android.graphics.Paint.Style.FILL
        paint.color = android.graphics.Color.WHITE
        runs.forEach { run ->
            val (x, y) = map.bitmapToView(run.x, run.baseline)
            canvas.drawText(run.text, x, y, paint)
        }
    }
    canvas.restoreToCount(checkpoint)
    if (!editing) return
    val caretRun = runs.lastOrNull()
    val caretX = if (caretRun == null || placeholder) view.l + font * 0.25f
    else map.bitmapToView(caretRun.x, caretRun.baseline).first + paint.measureText(caretRun.text) + font * 0.12f
    val caretY = if (caretRun == null) view.t + font * 0.2f
    else map.bitmapToView(caretRun.x, caretRun.baseline).second - font * 0.75f
    drawRect(
        Color(0xFF8CB4FF),
        topLeft = Offset(caretX, caretY),
        size = Size((font * 0.08f).coerceAtLeast(2f), font * 0.9f),
    )
}

internal fun DrawScope.drawArrow(map: FrameMap, arrow: RegionMark.Arrow) {
    val (x1, y1) = map.bitmapToView(arrow.x1, arrow.y1)
    val (x2, y2) = map.bitmapToView(arrow.x2, arrow.y2)
    val head = arrowHead(x1, y1, x2, y2, length = 18.dp.toPx()) ?: return
    drawLine(MarkInk, Offset(x1, y1), Offset((head.leftX + head.rightX) / 2f, (head.leftY + head.rightY) / 2f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
    val path = Path().apply {
        moveTo(head.tipX, head.tipY)
        lineTo(head.leftX, head.leftY)
        lineTo(head.rightX, head.rightY)
        close()
    }
    drawPath(path, MarkInk)
}
