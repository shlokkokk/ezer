package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.tool.Verb

/** Sees that a model works through a list by hand: open, look, go back, three times in a row. It is told once that `do_each` does this in one go. */
internal class EachLoopDetector {
    private val steps = ArrayDeque<Verb>()
    private var done = false

    fun reset() = steps.clear()

    /** True once, when the third round is complete. */
    fun feed(verb: Verb?, ok: Boolean): Boolean {
        if (verb == Verb.DoEach) done = true
        if (!ok || verb !in BY_HAND) { reset(); return false }
        steps += verb!!
        if (steps.size > REPEATS * LONGEST) steps.removeFirst()
        if (done || (2..LONGEST).none(::threeRoundsOf)) return false
        done = true
        return true
    }

    private fun threeRoundsOf(length: Int): Boolean {
        val round = steps.takeLast(length)
        val from = steps.size - REPEATS * length
        return from >= 0 && (from until steps.size).all { steps[it] == round[(it - from) % length] } && Verb.Tap in round && round.count { it == Verb.Back } == 1
    }

    companion object {
        const val REPEATS = 3
        private const val LONGEST = 5
        private val BY_HAND = setOf(
            Verb.Observe, Verb.ListElements, Verb.Tap, Verb.Back, Verb.Scroll, Verb.Swipe, Verb.TypeText, Verb.ClearText, Verb.PressKey, Verb.Wait, Verb.WaitFor,
        )
    }
}
