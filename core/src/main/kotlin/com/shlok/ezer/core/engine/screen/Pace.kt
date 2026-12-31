package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlin.math.hypot
import kotlin.math.min
import kotlin.random.Random

/** How a hand moves: a little unevenly, on a bow, slow at both ends. */
object Pace {
    fun pick(r: Random, range: LongRange): Long = if (range.first >= range.last) range.first else r.nextLong(range.first, range.last + 1)

    fun pick(r: Random, range: IntRange): Int = if (range.first >= range.last) range.first else r.nextInt(range.first, range.last + 1)

    /** How far a way of [length] bends, to one side or the other: up to the share [fraction] of it, never more than [max]. */
    fun bow(r: Random, length: Double, fraction: Double, max: Double): Double = min(length * fraction, max).let { (r.nextDouble() * 2 - 1) * it }

    /** The point that pulls the way from [a] to [b] aside by [bow]. */
    fun control(a: Pair<Double, Double>, b: Pair<Double, Double>, bow: Double): Pair<Double, Double> {
        val (dx, dy) = b.first - a.first to b.second - a.second
        val length = hypot(dx, dy).coerceAtLeast(1.0)
        return (a.first + b.first) / 2 - dy / length * bow to (a.second + b.second) / 2 + dx / length * bow
    }

    /** Where one is on the bow after the share [t] of it. */
    fun bezier(a: Pair<Double, Double>, c: Pair<Double, Double>, b: Pair<Double, Double>, t: Double): Pair<Double, Double> {
        fun at(p: Double, q: Double, s: Double) = (1 - t) * (1 - t) * p + 2 * (1 - t) * t * q + t * t * s
        return at(a.first, c.first, b.first) to at(a.second, c.second, b.second)
    }

    fun ease(t: Double): Double = t * t * (3 - 2 * t)
}

/** How careful one is on a site or in an app. */
enum class PlacePace {
    NORMAL, CAREFUL;

    companion object {
        fun of(id: String?): PlacePace = if (id == "careful") CAREFUL else NORMAL
    }
}

object ElementContext {
    /** What stands in the same row as [e]. */
    fun row(e: UiElement, s: ScreenSnapshot): List<UiElement> {
        if (e.bounds.size != 4) return emptyList()
        fun beside(a: UiElement, b: UiElement) = (a.bounds[1] + a.bounds[3]) / 2 in b.bounds[1]..b.bounds[3]
        return s.elements.filter { it.ref != e.ref && it.bounds.size == 4 && (beside(it, e) || beside(e, it)) }
    }
}
