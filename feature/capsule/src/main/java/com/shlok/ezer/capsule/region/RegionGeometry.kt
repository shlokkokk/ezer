package com.shlok.ezer.capsule.region

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class PxRect(val l: Int, val t: Int, val r: Int, val b: Int) {
    val width: Int get() = r - l
    val height: Int get() = b - t
    val empty: Boolean get() = width <= 0 || height <= 0

    init {
        require(r >= l && b >= t)
    }

    fun contains(x: Int, y: Int): Boolean = x in l until r && y in t until b

    
    fun contains(other: PxRect, tolerance: Int = 0): Boolean =
        other.l >= l - tolerance && other.t >= t - tolerance && other.r <= r + tolerance && other.b <= b + tolerance

    fun intersect(other: PxRect): PxRect? {
        val nl = max(l, other.l)
        val nt = max(t, other.t)
        val nr = min(r, other.r)
        val nb = min(b, other.b)
        return if (nr > nl && nb > nt) PxRect(nl, nt, nr, nb) else null
    }
}

internal data class FrameMap(
    val viewW: Int,
    val viewH: Int,
    val bitmapW: Int,
    val bitmapH: Int,
    val scale: Float,
    val originX: Float,
    val originY: Float,
) {
    
    fun viewToBitmap(x: Float, y: Float): Pair<Float, Float>? {
        if (scale <= 0f) return null
        val bx = (x - originX) / scale
        val by = (y - originY) / scale
        if (bx < -0.5f || by < -0.5f || bx > bitmapW + 0.5f || by > bitmapH + 0.5f) return null
        return bx.coerceIn(0f, bitmapW.toFloat()) to by.coerceIn(0f, bitmapH.toFloat())
    }

    
    fun viewToBitmapClamped(x: Float, y: Float): Pair<Float, Float> {
        if (scale <= 0f) return 0f to 0f
        val bx = ((x - originX) / scale).coerceIn(0f, bitmapW.toFloat())
        val by = ((y - originY) / scale).coerceIn(0f, bitmapH.toFloat())
        return bx to by
    }

    fun bitmapToView(x: Float, y: Float): Pair<Float, Float> = originX + x * scale to originY + y * scale

    fun viewRectOf(rect: PxRect): ViewRect {
        val (l, t) = bitmapToView(rect.l.toFloat(), rect.t.toFloat())
        val (r, b) = bitmapToView(rect.r.toFloat(), rect.b.toFloat())
        return ViewRect(l, t, r, b)
    }

    companion object {
        fun of(viewW: Int, viewH: Int, bitmapW: Int, bitmapH: Int): FrameMap {
            if (viewW <= 0 || viewH <= 0 || bitmapW <= 0 || bitmapH <= 0) {
                return FrameMap(viewW, viewH, bitmapW, bitmapH, 1f, 0f, 0f)
            }
            val scale = min(viewW.toFloat() / bitmapW, viewH.toFloat() / bitmapH)
            val cw = bitmapW * scale
            val ch = bitmapH * scale
            return FrameMap(viewW, viewH, bitmapW, bitmapH, scale, (viewW - cw) / 2f, (viewH - ch) / 2f)
        }
    }
}

internal data class ViewRect(val l: Float, val t: Float, val r: Float, val b: Float) {
    val width: Float get() = r - l
    val height: Float get() = b - t
}

internal fun fitCrop(
    viewW: Float,
    viewH: Float,
    cropW: Int,
    cropH: Int,
    padL: Float,
    padT: Float,
    padR: Float,
    padB: Float,
): ViewRect? {
    if (viewW <= 0f || viewH <= 0f || cropW <= 0 || cropH <= 0) return null
    val availW = (viewW - padL - padR).coerceAtLeast(1f)
    val availH = (viewH - padT - padB).coerceAtLeast(1f)
    val scale = min(availW / cropW, availH / cropH)
    val w = cropW * scale
    val h = cropH * scale
    val l = padL + (availW - w) / 2f
    val t = padT + (availH - h) / 2f
    return ViewRect(l, t, l + w, t + h)
}

internal fun cropFrame(viewW: Int, viewH: Int, bitmapW: Int, bitmapH: Int, crop: PxRect, dst: ViewRect): FrameMap {
    val scale = if (crop.width > 0) dst.width / crop.width else 1f
    return FrameMap(viewW, viewH, bitmapW, bitmapH, scale, dst.l - crop.l * scale, dst.t - crop.t * scale)
}

internal data class DimBand(val l: Float, val t: Float, val r: Float, val b: Float)

internal fun dimBands(viewW: Float, viewH: Float, insetTop: Float, hole: ViewRect?): List<DimBand> {
    if (viewW <= 0f || viewH <= 0f) return emptyList()
    val top = insetTop.coerceIn(0f, viewH)
    fun band(l: Float, t: Float, r: Float, b: Float) = if (r > l && b > t) DimBand(l, t, r, b) else null
    val holeL = hole?.l?.coerceIn(0f, viewW)
    val holeR = hole?.r?.coerceIn(0f, viewW)
    val holeT = hole?.t?.coerceIn(0f, viewH)
    val holeB = hole?.b?.coerceIn(0f, viewH)
    if (holeL == null || holeR == null || holeT == null || holeB == null || holeR <= holeL || holeB <= holeT) {
        return listOfNotNull(band(0f, top, viewW, viewH))
    }
    val rowTop = max(holeT, top)
    return listOfNotNull(
        band(0f, top, viewW, rowTop),
        if (holeB > rowTop) band(0f, rowTop, holeL, holeB) else null,
        if (holeB > rowTop) band(holeR, rowTop, viewW, holeB) else null,
        band(0f, max(holeB, top), viewW, viewH),
    )
}

internal fun aspectShift(w1: Int, h1: Int, w2: Int, h2: Int): Boolean {
    if (minOf(w1, h1, w2, h2) <= 0) return false
    val a = w1.toFloat() / h1
    val b = w2.toFloat() / h2
    return abs(a - b) / max(a, b) > ASPECT_SHIFT
}

internal fun normToPx(n: Int, size: Int): Int {
    if (size <= 0) return 0
    return (n.coerceIn(0, 999) * size / 999.0).roundToInt().coerceIn(0, size)
}

internal fun scaleRect(rect: PxRect, fromW: Int, fromH: Int, toW: Int, toH: Int): PxRect {
    if (fromW <= 0 || fromH <= 0 || toW <= 0 || toH <= 0) return PxRect(0, 0, 0, 0)
    fun sx(v: Int) = (v.toDouble() * toW / fromW).roundToInt().coerceIn(0, toW)
    fun sy(v: Int) = (v.toDouble() * toH / fromH).roundToInt().coerceIn(0, toH)
    return boxInside(sx(rect.l), sy(rect.t), sx(rect.r), sy(rect.b), PxRect(0, 0, toW, toH))
}

internal fun boxInside(l0: Int, t0: Int, r0: Int, b0: Int, bounds: PxRect): PxRect {
    if (bounds.width <= 0 || bounds.height <= 0) return PxRect(bounds.l, bounds.t, bounds.l, bounds.t)
    var l = min(l0, r0)
    var r = max(l0, r0)
    var t = min(t0, b0)
    var b = max(t0, b0)
    l = l.coerceIn(bounds.l, bounds.r - 1)
    t = t.coerceIn(bounds.t, bounds.b - 1)
    r = r.coerceIn(l + 1, bounds.r)
    b = b.coerceIn(t + 1, bounds.b)
    return PxRect(l, t, r, b)
}

private const val ASPECT_SHIFT = 0.08f
