package com.shlok.ezer.core.voice

import kotlin.math.sqrt

/** Cuts what the user says, one phrase at a time, out of a stream of sound. It knows no words, only when somebody speaks. */
class TakeCutter {
    private val before = ArrayDeque<ShortArray>()
    private val take = mutableListOf<ShortArray>()
    private var room = 0.0
    private var peak = 0.0
    private var quietest = Double.MAX_VALUE
    private var quiet = 0

    /** How loud the last chunk was above the room, from 0 to 1. */
    @Volatile var level = 0f
        private set

    val speaking: Boolean get() = take.isNotEmpty()

    /** Everything from just before the first sound until it is quiet again, once it is. */
    fun pass(chunk: ShortArray): ShortArray? {
        val loud = sqrt(chunk.sumOf { it.toDouble() * it } / maxOf(1, chunk.size))
        if (room == 0.0) room = loud.coerceIn(QUIETEST, LOUD_ROOM)
        val speech = maxOf(room * ABOVE, QUIETEST * ABOVE)
        level = ((loud - room) / FULL).coerceIn(0.0, 1.0).let { sqrt(it).toFloat() }
        if (take.isEmpty()) {
            if (loud <= speech) {
                room += (loud.coerceAtLeast(QUIETEST) - room) * 0.2
                before.addLast(chunk.copyOf())
                if (before.size > BEFORE) before.removeFirst()
                return null
            }
            take += before
            before.clear()
            peak = 0.0
            quietest = Double.MAX_VALUE
            quiet = 0
        }
        take += chunk.copyOf()
        peak = maxOf(peak, loud)
        quietest = minOf(quietest, loud)
        // The end of a word is soft, and there is a short silence between two words.
        if (loud > maxOf(speech, peak * 0.1)) quiet = 0 else quiet++
        if (quiet < AFTER && take.size < MOST) return null
        // It never got quiet: that is a machine, not a phrase, and from now on it is part of the room.
        if (quiet < AFTER) room = quietest.coerceIn(QUIETEST, LOUD_ROOM)
        return ShortArray(take.sumOf { it.size }).also { all -> var at = 0; for (c in take) { c.copyInto(all, at); at += c.size }; take.clear() }
    }

    private companion object {
        const val BEFORE = 4
        const val AFTER = 5
        const val MOST = 40
        const val ABOVE = 2.2
        const val QUIETEST = 40.0
        const val LOUD_ROOM = 2_000.0
        const val FULL = 5_000.0
    }
}
