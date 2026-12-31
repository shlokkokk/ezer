package com.shlok.ezer.core.engine.phone

import kotlin.math.abs
import kotlin.math.ln

/** Turns a wheel that can only be dragged. After every drag it looks where the wheel stopped and learns from that how it moves. */
class WheelDrags(private val target: String, rowHeight: Int, private val maxMoves: Int = 5, private val maxStill: Int = 3) {
    sealed interface Step {
        data object Done : Step

        /** Moves what is shown up by [steps] items, down if less than zero. [boost]: by how much further to drag than that. */
        data class Drag(val steps: Int, val boost: Double = 1.0, val slow: Boolean = true) : Step
        data class Stop(val reason: String) : Step
    }

    /** How far a drag has to go for one item. */
    var itemHeight: Int = rowHeight
        private set

    /** What the height looked like before a drag showed better. */
    private var seenHeight = rowHeight
    private var measured = false
    private val numeric = WheelMath.numericTarget(target)
    private var increasing = true
    private var directionKnown = false
    private var modulus: Int? = null
    private var last: String? = null
    private var drag: Step.Drag? = null
    private var scanDown = true
    private var scanTurned = false
    private var moves = 0
    private var sighted = false
    private var still = 0

    /** [items], [centers]: what the wheel shows, from top to bottom. [dragged]: how far the last drag went, up being more than zero. */
    fun next(items: List<String>, selected: Int, centers: List<Int> = emptyList(), dragged: Int = 0): Step {
        val now = items.getOrNull(selected) ?: return Step.Stop("unknown_value")
        if (WheelMath.matches(now, target)) return Step.Done
        modulus = WheelMath.modulus(items) ?: modulus
        if (!measured) WheelMath.itemHeight(centers)?.takeIf { it > 0 }?.let { seenHeight = it; itemHeight = it }
        if (numeric != null && WheelMath.ends(items)?.let { numeric !in it } == true) return Step.Stop("at_end")
        val before = drag
        val stuck = before != null && WheelMath.normalize(now) == WheelMath.normalize(last.orEmpty())
        if (before != null) { if (stuck) still++ else { still = 0; moves++; if (numeric == null) measure(items, selected, dragged) else learn(before, now, dragged, atEnd(items, selected, true) || atEnd(items, selected, false)) } }
        last = now
        if (numeric != null && !directionKnown) WheelMath.falling(items.mapNotNull(WheelMath::number))?.let { increasing = !it }

        val byNumber = numeric != null && WheelMath.number(now) != null
        var steps = WheelMath.stepsTo(items, selected, target, increasing, modulus)
        if (steps == 0 && WheelMath.ends(items) == null) {
            // As long as it was only guessed to be, the wheel would have shown the value here.
            modulus = null
            steps = WheelMath.stepsTo(items, selected, target, increasing)
        }
        val goal = when {
            steps == 0 -> return Step.Stop("at_end")
            steps != null -> steps
            byNumber -> return Step.Stop("unknown_value")
            else -> {
                if (before != null && atEnd(items, selected, scanDown)) {
                    if (scanTurned) return Step.Stop("at_end")
                    scanTurned = true
                    scanDown = !scanDown
                    still = 0
                }
                maxOf(1, items.size - 1) * if (scanDown) 1 else -1
            }
        }
        if (before != null && steps != null && before.steps > 0 == goal > 0 && atEnd(items, selected, goal > 0)) return Step.Stop("at_end")
        if (still >= maxStill) return Step.Stop("not_moving")
        if (steps != null && !sighted) {
            // The drags it took to find the value do not count for reaching it.
            sighted = true
            moves = 0
        }
        if (moves >= if (sighted) maxMoves else maxMoves * SCANS) return Step.Stop("not_reached")
        // A wheel that did not move may want to be dragged faster, and a single item further.
        return Step.Drag(goal, if (abs(goal) == 1) 1 + BOOST * still else 1.0, slow = still % 2 == 0).also { drag = it }
    }

    /** Nothing more is shown in that direction, and a wheel that goes round always shows more. */
    private fun atEnd(items: List<String>, selected: Int, down: Boolean): Boolean =
        modulus == null && items.size > 1 && selected == if (down) items.lastIndex else 0

    private fun learn(before: Step.Drag, now: String, dragged: Int, ended: Boolean) {
        val from = WheelMath.number(last) ?: return
        val to = WheelMath.number(now) ?: return
        val asked = before.steps
        val fits = { way: Int -> way != 0 && (!directionKnown || (way > 0 == asked > 0) == increasing) }
        val off = { way: Int -> abs(ln(abs(way) / abs(asked).toDouble())) }
        // It may have gone round, even more than once, so the way it really went is the one closest to what was asked for.
        fun round(whole: Int) = (-ROUNDS..ROUNDS).map { to - from + it * whole }.filter(fits).minByOrNull { off(it) + if (it > 0 == asked > 0 == increasing) 0.0 else UNLIKELY }
        val straight = (to - from).takeIf { fits(it) && off(it) <= ln(MISJUDGED) }
        val way = modulus?.let(::round) ?: straight ?: CLOCKS.firstOrNull { whole ->
            !ended && maxOf(from, to) <= whole && round(whole)?.let { off(it) < ln(CLOSE) } == true
        }?.let { modulus = it; round(it) } ?: (to - from)
        increasing = way > 0 == asked > 0
        directionKnown = true
        calibrate(dragged, way)
    }

    /** Words have no distance, but the one that was in the middle may still be in sight. */
    private fun measure(items: List<String>, selected: Int, dragged: Int) {
        val from = items.indexOf(last)
        if (from >= 0 && items.lastIndexOf(last) == from && !atEnd(items, selected, dragged > 0)) calibrate(dragged, selected - from)
    }

    /** A wheel that hit its end moved less than it could have, so not everything is believed. */
    private fun calibrate(dragged: Int, moved: Int) {
        WheelMath.calibrated(dragged, moved)?.takeIf { it in seenHeight / 3..seenHeight * 3 }?.let { itemHeight = it; measured = true }
    }

    private companion object {
        const val BOOST = 0.6
        const val SCANS = 4
        const val ROUNDS = 3
        /** What it takes to believe that a wheel turns the other way than it looks. */
        const val UNLIKELY = 0.5
        /** How wrong the height of an item may be guessed at first, and how sure it must be that an unseen wheel goes round. */
        const val MISJUDGED = 2.5
        const val CLOSE = 1.7
        val CLOCKS = listOf(24, 12, 60)
    }
}
