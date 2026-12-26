package com.shlok.ezer.core.engine.web.cdp

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.random.Random

/** How quickly the mouse and the keys move. Without a [random] everything happens at once. */
class InputPacing private constructor(private val random: Random?, val limits: Limits) {
    data class Limits(
        val moveSteps: IntRange = 4..9, val moveStepMs: LongRange = 8L..22L,
        /** How far from its goal the mouse starts when nobody knows where it is. */
        val approachPx: IntRange = 60..180,
        val dwellMs: LongRange = 40L..120L, val pressMs: LongRange = 50L..120L, val keyHoldMs: LongRange = 25L..70L, val keyGapMs: LongRange = 35L..120L,
        val modifierGapMs: LongRange = 15L..45L, val wheelGapMs: LongRange = 25L..70L, val wheelNotchPx: Double = 53.0, val maxNotches: Int = 12,
        /** Longer texts are put in at once. */
        val maxKeyedChars: Int = 30,
        val bowFraction: Double = 0.12, val maxBowPx: Double = 40.0,
    )

    val paced: Boolean get() = random != null

    fun dwell(): Long = pick(limits.dwellMs)
    fun press(): Long = pick(limits.pressMs)
    fun keyHold(): Long = pick(limits.keyHoldMs)
    fun keyGap(): Long = pick(limits.keyGapMs)
    fun modifierGap(): Long = pick(limits.modifierGapMs)
    fun moveStep(): Long = pick(limits.moveStepMs)
    fun wheelGap(): Long = pick(limits.wheelGapMs)

    private fun pick(range: LongRange): Long = random?.nextLong(range.first, range.last + 1) ?: 0

    /** Where the mouse comes from when it has not moved before. */
    fun origin(x: Double, y: Double): Pair<Double, Double> {
        val r = random ?: return x to y
        val far = r.nextInt(limits.approachPx.first, limits.approachPx.last + 1).toDouble()
        val angle = r.nextDouble(0.0, 2 * Math.PI)
        // Beyond the left or upper edge there is no page.
        return maxOf(0.0, x + far * cos(angle)) to maxOf(0.0, y + far * sin(angle))
    }

    /** The points on the way, the goal last: a slight bow that slows down towards the end. */
    fun path(from: Pair<Double, Double>, to: Pair<Double, Double>): List<Pair<Double, Double>> {
        val dx = to.first - from.first; val dy = to.second - from.second
        val far = hypot(dx, dy)
        if (random == null || far < SHORTEST_PATH) return listOf(to)
        val steps = random.nextInt(limits.moveSteps.first, limits.moveSteps.last + 1)
        val bow = min(far * limits.bowFraction, limits.maxBowPx) * random.nextDouble(-1.0, 1.0)
        return (1..steps).map { i ->
            if (i == steps) return@map to
            val t = i.toDouble() / steps
            val along = t * (2 - t)
            val aside = bow * sin(Math.PI * along)
            from.first + dx * along - dy / far * aside to from.second + dy * along + dx / far * aside
        }
    }

    /** A wheel turns in notches. A long way takes bigger ones instead of more. */
    fun notches(delta: Double): List<Double> {
        if (delta == 0.0) return emptyList()
        if (random == null) return listOf(delta)
        val count = ceil(abs(delta) / limits.wheelNotchPx - 1e-9).toInt()
        if (count > limits.maxNotches) return List(limits.maxNotches) { delta / limits.maxNotches }
        val full = sign(delta) * limits.wheelNotchPx
        return List(count - 1) { full } + (delta - (count - 1) * full)
    }

    companion object {
        private const val SHORTEST_PATH = 3.0
        val Instant: InputPacing = InputPacing(null, Limits())
        fun human(random: Random = Random.Default, limits: Limits = Limits()): InputPacing = InputPacing(random, limits)
    }
}

/** Which parts of a text are typed key by key. The rest has no key every keyboard agrees on and is put in as text. */
object TypingRuns {
    data class Run(val text: String, val keyed: Boolean)

    fun keyable(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == ' '

    fun split(text: String): List<Run> {
        val runs = ArrayList<Run>()
        var from = 0
        for (i in 1..text.length) if (i == text.length || keyable(text[i]) != keyable(text[from])) {
            runs += Run(text.substring(from, i), keyable(text[from]))
            from = i
        }
        return runs
    }
}
