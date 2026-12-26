package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.tool.Verb

/**
 * Detects repetitive manual loops (3 consecutive repeats of a motif of length 2..5
 * containing exactly 1 Back and at least 1 Tap) that could be replaced by DoEach.
 */
class EachLoopDetector {
    private val window = ArrayDeque<Verb>()
    private var armed = true

    fun reset() {
        window.clear()
        armed = true
    }

    fun disarm() {
        armed = false
        window.clear()
    }

    /**
     * Feeds the latest executed verb. Returns true if a looping motif was detected.
     */
    fun feed(verb: Verb?, ok: Boolean): Boolean {
        if (verb == Verb.DoEach) {
            disarm()
            return false
        }
        if (!armed) return false
        if (verb == null || !ok || verb !in COUNTED) {
            window.clear()
            return false
        }
        window.addLast(verb)
        while (window.size > WINDOW) {
            window.removeFirst()
        }
        val detected = hasMotif(window.toList())
        if (detected) {
            window.clear()
        }
        return detected
    }

    companion object {
        const val REPEATS = 3
        const val MAX_MOTIF = 5
        const val WINDOW = 15

        val COUNTED: Set<Verb> = setOf(
            Verb.Observe,
            Verb.ListElements,
            Verb.Tap,
            Verb.TypeText,
            Verb.ClearText,
            Verb.Scroll,
            Verb.Swipe,
            Verb.Back,
            Verb.PressKey,
            Verb.Wait,
            Verb.WaitFor,
        )

        fun hasMotif(verbs: List<Verb>): Boolean {
            val n = verbs.size
            for (len in 2..MAX_MOTIF) {
                val needed = len * REPEATS
                if (n < needed) continue
                val start = n - needed
                val motif = verbs.subList(start, start + len)
                if (motif.count { it == Verb.Back } != 1) continue
                if (Verb.Tap !in motif) continue
                var allMatch = true
                for (r in 1 until REPEATS) {
                    val chunkStart = start + r * len
                    for (i in 0 until len) {
                        if (verbs[chunkStart + i] != motif[i]) {
                            allMatch = false
                            break
                        }
                    }
                    if (!allMatch) break
                }
                if (allMatch) return true
            }
            return false
        }
    }
}
