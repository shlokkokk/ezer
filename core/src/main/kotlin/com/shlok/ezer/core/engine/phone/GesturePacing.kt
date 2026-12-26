package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.DOUBLE_TAP_GAP_MS
import kotlin.math.hypot
import kotlin.math.min
import kotlin.random.Random

/** How a finger comes down, stays and moves. Without [random] straight, even and exactly where it was asked for. */
class GesturePacing(private val random: Random?, val limits: Limits = Limits()) {
    data class Limits(
        val approachMs: LongRange = 30L..120L, val pressMs: LongRange = 50L..120L, val doublePressMs: LongRange = 40L..90L, val doubleGapMs: LongRange = 80L..140L,
        /** How far from the middle of an element a finger lands, as a part of its size. Small ones are hit in the middle. */
        val jitterFraction: Double = 0.2, val maxJitterPx: Int = 12, val minJitterSpanPx: Int = 24,
        /** For a tap on a place instead of an element. */
        val pointJitterPx: Int = 3,
        val durationJitter: Double = 0.08,
        /** A long press may only get longer. */
        val holdStretch: Double = 0.12,
        /** A shorter way than this is a finger that stays. */
        val stillPx: Double = 3.0,
        val bowFraction: Double = 0.06, val maxBowPx: Double = 30.0,
        val sampleMs: LongRange = 8L..16L, val maxPoints: Int = 600,
        /** From this long on it is a drag, which stops before the finger leaves. A quicker one is a throw. */
        val dragMs: Long = 800,
        /** How fast a throw still is at its end, as a part of its average. */
        val flingEndSpeed: ClosedFloatingPointRange<Double> = 0.9..1.0,
    )

    data class Point(val x: Double, val y: Double, val t: Long)

    data class Stroke(val points: List<Point>) {
        val durationMs: Long get() = points.last().t
    }

    val paced: Boolean get() = random != null

    fun approach(): Long = pick(limits.approachMs, 0)
    fun press(): Long = pick(limits.pressMs, TAP_MS)
    fun doublePress(): Long = pick(limits.doublePressMs, TAP_MS)
    fun doubleGap(): Long = pick(limits.doubleGapMs, DOUBLE_TAP_GAP_MS)

    private fun pick(range: LongRange, exact: Long): Long = random?.within(range) ?: exact

    /** Where to tap an element with these edges. */
    fun within(left: Int, top: Int, right: Int, bottom: Int): Pair<Int, Int> = landing(left, right) to landing(top, bottom)

    private fun landing(from: Int, to: Int): Int {
        val middle = Math.floorDiv(from + to, 2)
        val size = to - from
        if (random == null || size < limits.minJitterSpanPx) return middle
        return middle + random.off(min((size * limits.jitterFraction).toInt(), limits.maxJitterPx))
    }

    fun near(x: Int, y: Int): Pair<Int, Int> = if (random == null) x to y else maxOf(0, x + random.off(limits.pointJitterPx)) to maxOf(0, y + random.off(limits.pointJitterPx))

    /** Up to [most] to either side, more often near the middle. */
    private fun Random.off(most: Int): Int = if (most <= 0) 0 else Math.floorDiv(nextInt(-most, most + 1) + nextInt(-most, most + 1), 2)

    /** For several fingers, which must all take the same time. */
    fun duration(ms: Long): Long = if (random == null) ms else (ms * (1 + random.nextDouble(-1.0, 1.0) * limits.durationJitter)).toLong().coerceAtLeast(1)

    /** The way of one finger along [path]. [bow]: between two points it may bend a little. [bounds]: width and height of the screen. */
    fun stroke(path: List<Pair<Double, Double>>, durationMs: Long, bow: Boolean = false, bounds: Pair<Int, Int>? = null): Stroke {
        val line = Line(path)
        if (random == null) return line.even(durationMs)
        if (line.length < limits.stillPx) return Stroke(listOf(path.first().at(0), path.last().at((durationMs * (1 + random.nextDouble() * limits.holdStretch)).toLong())))
        val whole = duration(durationMs)
        val side = if (bow && path.size == 2) min(line.length * limits.bowFraction, limits.maxBowPx) * random.nextDouble(-1.0, 1.0) else 0.0
        val end = if (durationMs >= limits.dragMs) 0.0 else random.nextDouble(limits.flingEndSpeed.start, limits.flingEndSpeed.endInclusive)
        val points = times(whole).map { t ->
            val done = progress(t.toDouble() / whole, end)
            // Half as far out as `side` in the middle, and back on the line at the end.
            val (x, y) = line.at(done, 2 * done * (1 - done) * side)
            if (bounds == null) Point(x, y, t) else Point(x.coerceIn(0.0, bounds.first - 1.0), y.coerceIn(0.0, bounds.second - 1.0), t)
        }
        return Stroke(listOf(path.first().at(0)) + points + path.last().at(whole))
    }

    /** The moments between start and end at which the screen notices the finger. */
    private fun times(whole: Long): List<Long> {
        val least = whole / (limits.maxPoints - 1) + 1
        return generateSequence(0L) { it + maxOf(random!!.within(limits.sampleMs), least) }.drop(1).takeWhile { it < whole }.toList()
    }

    /** A line through several points, asked by how much of it is done. */
    private class Line(private val path: List<Pair<Double, Double>>) {
        private val upTo = path.zipWithNext { a, b -> hypot(b.first - a.first, b.second - a.second) }.runningFold(0.0, Double::plus)
        val length = upTo.last()

        fun even(ms: Long): Stroke {
            if (path.size == 1) return Stroke(listOf(path[0].at(0), path[0].at(ms)))
            return Stroke(path.mapIndexed { i, p -> p.at(if (i == path.lastIndex) ms else if (length == 0.0) ms * i / path.lastIndex else (ms * upTo[i] / length).toLong()) })
        }

        fun at(done: Double, aside: Double): Pair<Double, Double> {
            val far = done * length
            val i = (1 until path.lastIndex).firstOrNull { upTo[it] >= far } ?: path.lastIndex
            val (x, y) = path[i - 1]
            val part = upTo[i] - upTo[i - 1]
            if (part == 0.0) return x to y
            val dx = (path[i].first - x) / part; val dy = (path[i].second - y) / part
            val on = far - upTo[i - 1]
            return x + dx * on - dy * aside to y + dy * on + dx * aside
        }
    }

    companion object {
        const val TAP_MS: Long = 50

        val Instant: GesturePacing = GesturePacing(null)

        fun human(random: Random = Random.Default, limits: Limits = Limits()): GesturePacing = GesturePacing(random, limits)

        /** How much of the way is done after [t] of the time: starts from rest and is [endSpeed] times as fast as the average at the end. */
        internal fun progress(t: Double, endSpeed: Double): Double = t * t * (3 - 2 * t) + endSpeed * t * t * (t - 1)

        private fun Pair<Double, Double>.at(t: Long) = Point(first, second, t)
    }
}
