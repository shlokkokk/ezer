package com.shlok.ezer.core.engine.phone

import kotlin.math.abs

/** Turns a wheel that takes steps forward and back, and looks after every few where it is. */
class WheelSteps(private val target: String, private val cap: Int = 80, private val burst: Int = 5) {
    sealed interface Step {
        data object Done : Step
        data class Act(val forward: Boolean, val count: Int) : Step
        data class Stop(val reason: String) : Step
    }

    var actions: Int = 0
        private set

    private val numeric = WheelMath.numericTarget(target)
    private var increasingForward = true
    private var directionKnown = false
    private var itemsPerAction = 1
    private var modulus: Int? = null
    private var last: String? = null
    private var act: Step.Act? = null
    private var turns = 0
    private var forwardIsDown = true
    private var scanForward = true
    private var scanTurned = false

    fun next(current: String?, visible: List<String> = emptyList()): Step {
        if (current == null) return Step.Stop("unknown_value")
        if (WheelMath.matches(current, target)) return Step.Done
        modulus = WheelMath.modulus(visible) ?: modulus
        // The whole wheel is known, and the value is not on it.
        if (numeric != null && WheelMath.ends(visible)?.let { numeric !in it } == true) return Step.Stop("at_end")
        val stuck = act != null && WheelMath.normalize(current) == WheelMath.normalize(last.orEmpty())
        val step = if (numeric != null && WheelMath.number(current) != null) towards(current, visible, stuck) else scan(current, visible, stuck)
        if (step !is Step.Act) return step
        if (act?.forward == !step.forward && ++turns > MOST_TURNS) return Step.Stop("overshoot")
        if (actions >= cap) return Step.Stop("cap")
        return Step.Act(step.forward, minOf(step.count, cap - actions)).also { act = it; last = current; actions += it.count }
    }

    private fun towards(current: String, visible: List<String>, stuck: Boolean): Step {
        // A wheel that goes round has no end.
        if (stuck) return Step.Stop(if (modulus != null) "not_moving" else "at_end")
        val before = act
        if (before != null) learn(before, current, visible)
        val far = WheelMath.itemsBetween(WheelMath.number(current)!!, numeric!!, modulus, visible)
        val steps = if (increasingForward) far else -far
        if (steps == 0) {
            if (WheelMath.ends(visible) != null) return Step.Stop("at_end")
            // As long as it was only guessed to be, the wheel would have shown the value here.
            modulus = null
            return towards(current, visible, stuck)
        }
        return Step.Act(steps > 0, (abs(steps) / itemsPerAction).coerceIn(1, burst))
    }

    private fun learn(before: Step.Act, current: String, visible: List<String>) {
        val from = WheelMath.number(last) ?: return
        val to = WheelMath.number(current) ?: return
        // From 58 to 3 in five steps: it did not go back 55, it went round.
        if (modulus == null && !directionKnown && to > from != before.forward) modulus = CLOCKS.find { it == abs(to - from) + before.count && it > 2 * before.count }
        val moved = WheelMath.itemsBetween(from, to, modulus, visible)
        if (!directionKnown) increasingForward = moved > 0 == before.forward
        directionKnown = true
        // Some wheels go on by a whole page.
        if (abs(moved) % before.count == 0) itemsPerAction = maxOf(1, abs(moved) / before.count)
    }

    /** Words have no order that could be known: once to one end, then to the other. */
    private fun scan(current: String, visible: List<String>, stuck: Boolean): Step {
        val at = visible.indexOf(current)
        val from = last?.let(visible::indexOf) ?: -1
        val before = act
        if (before != null && at >= 0 && from >= 0 && at != from) {
            forwardIsDown = at > from == before.forward
            if (abs(at - from) % before.count == 0) itemsPerAction = abs(at - from) / before.count
        }
        val seen = visible.indexOfFirst { WheelMath.matches(it, target) }
        if (!stuck && at >= 0 && seen >= 0) {
            val forward = (seen > at) == forwardIsDown
            // Before the direction is known a second step could lead away from it.
            return Step.Act(forward, if (before == null) 1 else (abs(seen - at) / itemsPerAction).coerceIn(1, burst))
        }
        if (stuck) {
            if (scanTurned) return Step.Stop("at_end")
            scanTurned = true
            scanForward = !scanForward
        }
        return Step.Act(scanForward, 1)
    }

    private companion object {
        const val MOST_TURNS = 3
        val CLOCKS = listOf(12, 24, 60)
    }
}
