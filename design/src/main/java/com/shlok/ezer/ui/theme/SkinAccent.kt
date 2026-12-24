package com.shlok.ezer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

object SkinAccent {
    
    private const val MIN_SHARE = 0.05
    private const val BUCKETS = 36
    private const val READABLE = 4.5

    
    fun hue(pixels: IntArray): Float? {
        val weight = DoubleArray(BUCKETS)
        val count = IntArray(BUCKETS)
        var total = 0
        for (p in pixels) {
            if ((p ushr 24 and 0xFF) < 128) continue
            total++
            val r = (p shr 16 and 0xFF) / 255f
            val g = (p shr 8 and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            val s = if (hi == 0f) 0f else (hi - lo) / hi
            if (s < 0.25f || hi < 0.2f) continue
            val bucket = (hueOf(r, g, b, hi, lo) / (360f / BUCKETS)).toInt().coerceIn(0, BUCKETS - 1)
            weight[bucket] += (s * hi).toDouble()
            count[bucket]++
        }
        if (total == 0) return null
        fun at(i: Int) = (i + BUCKETS) % BUCKETS
        val best = (0 until BUCKETS).maxBy { weight[at(it - 1)] + weight[it] + weight[at(it + 1)] }
        val share = (count[at(best - 1)] + count[best] + count[at(best + 1)]).toDouble() / total
        if (share < MIN_SHARE) return null
        var sum = 0.0
        var w = 0.0
        for (d in -1..1) {
            val i = at(best + d)
            sum += (best + d + 0.5) * (360.0 / BUCKETS) * weight[i]
            w += weight[i]
        }
        return (((sum / w) % 360 + 360) % 360).toFloat()
    }

    
    /** The accent for [hue], as strong as it can be while it is still readable as text, also on its own soft background. */
    fun tone(hue: Float, dark: Boolean): Pair<Color, Color> {
        val base = if (dark) DarkColors else LightColors
        val softAlpha = base.accentSoft.alpha
        for (step in 0..60) {
            val c = Color.hsl(hue, 0.7f, if (dark) 0.55f + step * 0.005f else 0.60f - step * 0.0075f)
            val soft = c.copy(alpha = softAlpha).compositeOver(base.surface)
            if (contrast(c, soft) >= READABLE && contrast(c, base.onAccent) >= READABLE) return c to base.onAccent
        }
        return base.accent to base.onAccent
    }

    internal fun hueOf(r: Float, g: Float, b: Float, hi: Float, lo: Float): Float {
        val d = hi - lo
        if (d == 0f) return 0f
        val h = when (hi) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return (h + 360f) % 360f
    }
}

internal fun contrast(a: Color, b: Color): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

internal fun luminance(c: Color): Double {
    fun channel(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
}
