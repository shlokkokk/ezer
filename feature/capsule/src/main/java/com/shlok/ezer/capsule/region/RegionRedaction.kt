package com.shlok.ezer.capsule.region

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.screen.user.ScreenLine
import com.shlok.ezer.core.engine.screen.user.UserScreenText
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.screen.uistate.normalize
import kotlin.math.max
import kotlin.math.min

internal data class RegionSpan(
    val text: String,
    val bounds: PxRect,
    val fromOcr: Boolean = false,
    val secret: Boolean = false,
    val authored: Boolean = false,
)

internal fun spansOf(
    elements: List<UiElement>,
    screenW: Int,
    screenH: Int,
    ocr: List<VisibleTextLine>?,
    bitmapW: Int,
    bitmapH: Int,
): List<RegionSpan> {
    val tree = elements.mapNotNull { element ->
        val b = element.bounds
        if (b.size < 4 || element.name.isBlank()) return@mapNotNull null
        val screen = pxOf(b, screenW, screenH) ?: return@mapNotNull null
        RegionSpan(element.name, scaleRect(screen, screenW, screenH, bitmapW, bitmapH), secret = element.secret)
    }
    val recognized = ocr.orEmpty().mapNotNull { line ->
        if (line.bounds.size < 4 || line.text.isBlank()) return@mapNotNull null
        val rect = pxOf(line.bounds, bitmapW, bitmapH) ?: return@mapNotNull null
        RegionSpan(line.text, rect, fromOcr = true)
    }
    return tree + recognized
}

internal object RegionText {
    const val TOLERANCE = 2

    fun apply(spans: List<RegionSpan>, marks: List<RegionMark>, crop: PxRect): Pair<List<ScreenLine>, Boolean> {
        if (crop.width <= 0 || crop.height <= 0) return emptyList<ScreenLine>() to false
        val inside = spans.filter { span ->
            !span.secret && span.text.isNotBlank() && !span.bounds.empty && crop.contains(span.bounds, TOLERANCE)
        }
        var live = inside.filterNot { isContainer(it, inside) }
        for (mark in marks) {
            when (mark) {
                is RegionMark.Mosaic -> {
                    if (mark.points.isEmpty()) continue
                    live = live.filterNot { strokeHits(it.bounds, mark.points, mark.radius, TOLERANCE.toFloat()) }
                }
                is RegionMark.Smear -> {
                    if (mark.points.isEmpty()) continue
                    live = live.filterNot { strokeHits(it.bounds, mark.points, mark.radius, TOLERANCE.toFloat()) }
                }
                is RegionMark.Box, is RegionMark.Oval, is RegionMark.Arrow -> Unit
                is RegionMark.Label -> {
                    if (mark.text.isBlank()) continue
                    if (!crop.contains(mark.bounds, TOLERANCE)) continue
                    live = live + RegionSpan(mark.text, mark.bounds, authored = true)
                }
            }
        }
        val lines = live.map { span ->
            val cx = (span.bounds.l + span.bounds.r) / 2 - crop.l
            val cy = (span.bounds.t + span.bounds.b) / 2 - crop.t
            ScreenLine(clip(span.text), normalize(cx, crop.width), normalize(cy, crop.height)) to span.fromOcr
        }.distinctBy { (line, _) -> Triple(line.text, line.x / 20, line.y / 20) }
            .sortedWith(compareBy({ it.first.y / ROW }, { it.first.x }))
            .take(UserScreenText.MAX_LINES)
        return lines.map { it.first } to lines.any { it.second }
    }

    
    private fun isContainer(span: RegionSpan, all: List<RegionSpan>): Boolean {
        if (span.authored) return false
        val inner = all.filter { other ->
            other !== span && span.bounds.contains(other.bounds, TOLERANCE) &&
                other.bounds.width.toLong() * other.bounds.height < span.bounds.width.toLong() * span.bounds.height
        }
        if (inner.isEmpty()) return false
        var rest = span.text
        inner.map { it.text.trim() }.sortedByDescending { it.length }.forEach { rest = rest.replace(it, "") }
        return rest.none { it.isLetterOrDigit() }
    }

    private fun clip(t: String): String {
        val one = t.replace('\n', ' ').trim()
        return if (one.length <= UserScreenText.MAX_CHARS) one else one.takeWhole(UserScreenText.MAX_CHARS) + "…"
    }

    private const val ROW = 12
}

internal const val SMEAR_INK = 0xFF1A1A1A.toInt()

internal fun strokeHits(rect: PxRect, points: List<Pair<Float, Float>>, radius: Float, extra: Float = 0f): Boolean {
    if (points.isEmpty() || rect.empty || radius < 0f) return false
    val reach = radius + extra
    val reach2 = reach * reach
    fun near(x: Float, y: Float): Boolean {
        val dx = when {
            x < rect.l -> rect.l - x
            x > rect.r -> x - rect.r
            else -> 0f
        }
        val dy = when {
            y < rect.t -> rect.t - y
            y > rect.b -> y - rect.b
            else -> 0f
        }
        return dx * dx + dy * dy <= reach2
    }
    if (points.size == 1) return near(points[0].first, points[0].second)
    fun nearSegment(ax: Float, ay: Float, bx: Float, by: Float): Boolean {
        if (rect.r < min(ax, bx) - reach || rect.l > max(ax, bx) + reach) return false
        if (rect.b < min(ay, by) - reach || rect.t > max(ay, by) + reach) return false
        if (near(ax, ay) || near(bx, by) || crosses(rect, ax, ay, bx, by)) return true
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 == 0f) return false
        fun corner(cx: Float, cy: Float): Boolean {
            val t = (((cx - ax) * dx + (cy - ay) * dy) / len2).coerceIn(0f, 1f)
            val ex = ax + dx * t - cx
            val ey = ay + dy * t - cy
            return ex * ex + ey * ey <= reach2
        }
        val l = rect.l.toFloat()
        val t = rect.t.toFloat()
        val r = rect.r.toFloat()
        val b = rect.b.toFloat()
        return corner(l, t) || corner(r, t) || corner(l, b) || corner(r, b)
    }
    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        if (nearSegment(a.first, a.second, b.first, b.second)) return true
    }
    return false
}

private fun crosses(rect: PxRect, ax: Float, ay: Float, bx: Float, by: Float): Boolean {
    val dx = bx - ax
    val dy = by - ay
    var t0 = 0f
    var t1 = 1f
    var p = -dx
    var q = ax - rect.l
    if (p == 0f) { if (q < 0f) return false } else { val r = q / p; if (p < 0f) { if (r > t1) return false; if (r > t0) t0 = r } else { if (r < t0) return false; if (r < t1) t1 = r } }
    p = dx
    q = rect.r - ax
    if (p == 0f) { if (q < 0f) return false } else { val r = q / p; if (p < 0f) { if (r > t1) return false; if (r > t0) t0 = r } else { if (r < t0) return false; if (r < t1) t1 = r } }
    p = -dy
    q = ay - rect.t
    if (p == 0f) { if (q < 0f) return false } else { val r = q / p; if (p < 0f) { if (r > t1) return false; if (r > t0) t0 = r } else { if (r < t0) return false; if (r < t1) t1 = r } }
    p = dy
    q = rect.b - ay
    if (p == 0f) { if (q < 0f) return false } else { val r = q / p; if (p < 0f) { if (r > t1) return false; if (r > t0) t0 = r } else { if (r < t0) return false; if (r < t1) t1 = r } }
    return true
}

internal fun mosaicStrokeBounds(
    width: Int,
    height: Int,
    points: List<Pair<Float, Float>>,
    radius: Float,
): PxRect? {
    if (points.isEmpty() || radius <= 0f || width <= 0 || height <= 0) return null
    var minX = width
    var minY = height
    var maxX = 0
    var maxY = 0
    points.forEach { (x, y) ->
        minX = min(minX, (x - radius).toInt())
        minY = min(minY, (y - radius).toInt())
        maxX = max(maxX, (x + radius).toInt())
        maxY = max(maxY, (y + radius).toInt())
    }
    val left = minX.coerceIn(0, width - 1)
    val top = minY.coerceIn(0, height - 1)
    val right = (maxX + 1).coerceIn(left + 1, width)
    val bottom = (maxY + 1).coerceIn(top + 1, height)
    return PxRect(left, top, right, bottom)
}

internal fun mosaicStrokePixels(
    pixels: IntArray,
    width: Int,
    height: Int,
    points: List<Pair<Float, Float>>,
    radius: Float,
): IntArray {
    val area = mosaicStrokeBounds(width, height, points, radius) ?: return pixels.copyOf()
    val out = pixels.copyOf()
    val block = radius.toInt().coerceIn(2, 48)
    var y = area.t
    val bottom = area.b
    val left = area.l
    val right = area.r
    while (y < bottom) {
        val bh = min(block, bottom - y)
        var x = left
        while (x < right) {
            val bw = min(block, right - x)
            val cell = PxRect(x, y, x + bw, y + bh)
            if (strokeHits(cell, points, radius)) {
                var a = 0L
                var r = 0L
                var g = 0L
                var b = 0L
                val count = bw * bh
                for (dy in 0 until bh) {
                    val row = (y + dy) * width
                    for (dx in 0 until bw) {
                        val c = pixels[row + x + dx]
                        a += (c ushr 24) and 0xFF
                        r += (c ushr 16) and 0xFF
                        g += (c ushr 8) and 0xFF
                        b += c and 0xFF
                    }
                }
                val color = ((a / count).toInt() shl 24) or ((r / count).toInt() shl 16) or
                    ((g / count).toInt() shl 8) or (b / count).toInt()
                for (dy in 0 until bh) {
                    val row = (y + dy) * width
                    for (dx in 0 until bw) out[row + x + dx] = color
                }
            }
            x += block
        }
        y += block
    }
    return out
}

internal fun mosaicPatch(
    source: IntArray,
    width: Int,
    height: Int,
    points: List<Pair<Float, Float>>,
    radius: Float,
): Pair<PxRect, IntArray>? {
    val area = mosaicStrokeBounds(width, height, points, radius) ?: return null
    val pw = area.width
    val ph = area.height
    if (pw <= 0 || ph <= 0) return null
    val patch = IntArray(pw * ph)
    for (row in 0 until ph) {
        System.arraycopy(source, (area.t + row) * width + area.l, patch, row * pw, pw)
    }
    val shifted = points.map { (it.first - area.l) to (it.second - area.t) }
    return area to mosaicStrokePixels(patch, pw, ph, shifted, radius)
}

internal fun smearPixels(
    pixels: IntArray,
    width: Int,
    height: Int,
    points: List<Pair<Float, Float>>,
    radius: Float,
    color: Int,
): IntArray {
    val out = pixels.copyOf()
    if (points.isEmpty() || radius <= 0f || width <= 0 || height <= 0) return out
    var minX = width
    var minY = height
    var maxX = 0
    var maxY = 0
    points.forEach { (x, y) ->
        minX = min(minX, x.toInt())
        minY = min(minY, y.toInt())
        maxX = max(maxX, x.toInt())
        maxY = max(maxY, y.toInt())
    }
    val pad = radius.toInt() + 1
    val left = (minX - pad).coerceIn(0, width - 1)
    val top = (minY - pad).coerceIn(0, height - 1)
    val right = (maxX + pad + 1).coerceIn(left + 1, width)
    val bottom = (maxY + pad + 1).coerceIn(top + 1, height)
    for (y in top until bottom) {
        val row = y * width
        for (x in left until right) {
            if (strokeHits(PxRect(x, y, x + 1, y + 1), points, radius)) out[row + x] = color
        }
    }
    return out
}

private fun pxOf(bounds: List<Int>, width: Int, height: Int): PxRect? {
    if (width <= 0 || height <= 0) return null
    val rect = boxInside(normToPx(bounds[0], width), normToPx(bounds[1], height), normToPx(bounds[2], width), normToPx(bounds[3], height), PxRect(0, 0, width, height))
    return rect.takeUnless { it.empty }
}
