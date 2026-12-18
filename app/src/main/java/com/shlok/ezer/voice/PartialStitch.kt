package com.shlok.ezer.voice

import kotlin.math.abs
import kotlin.math.floor

internal class PartialStitch {
    
    var carried = ""
        private set

    
    var tail = ""
        private set

    
    private var anchor = 0
    private var lastStart = 0L
    private var lastDuration = 0L
    private var seen = false

    
    fun reset() {
        carried = ""; tail = ""; anchor = 0; lastStart = 0; lastDuration = 0; seen = false
    }

    
    fun feed(partial: String, startMs: Long?, durationMs: Long?) {
        if (partial.isEmpty()) return
        val start = startMs ?: lastStart
        if (seen && (start > lastStart || carried.isNotEmpty())) merge(partial, start)
        else { tail = partial; anchor = carried.length }
        seen = true
        lastStart = start
        lastDuration = durationMs ?: lastDuration
    }

    private fun merge(next: String, start: Long) {
        val shown = carried + tail
        val old = letters(shown)
        val new = letters(next)
        val from = old.indexOfFirst { it.index >= anchor }.let { if (it < 0) old.size else it }
        val span = lastDuration - lastStart
        val estimate = if (span > 0) from + (old.size - from) * ((start - lastStart).toDouble() / span) else from.toDouble()

        var at = -1
        var atScore = 0
        var atDistance = 0.0
        val look = minOf(LOOK, new.size)
        for (k in from until old.size) {
            val n = minOf(look, old.size - k)
            if (n < 2) break
            var score = 0
            for (i in 0 until n) if (old[k + i].char == new[i].char) score++
            if (score < minOf(3, n) || 2 * score < n) continue
            val distance = abs(k - estimate)
            if (at < 0 || score > atScore || (score == atScore && distance < atDistance)) { at = k; atScore = score; atDistance = distance }
        }
        if (at < 0) {
            val k = floor(estimate + 0.5).toInt().coerceIn(from, old.size)
            val cut = if (k < old.size) old[k].index else shown.length
            carried = shown.substring(0, cut); tail = next; anchor = cut
            return
        }
        val cut = old[at].index
        for (j in HOLD until HOLD + REACH) {
            for (shift in SHIFTS) {
                val i = at + j + shift
                if (i < at || i + RUN > old.size || j + RUN > new.size) continue
                if ((0 until RUN).any { old[i + it].char != new[j + it].char }) continue
                if (midWord(shown, old[i].index) || midWord(next, new[j].index)) continue
                carried = shown.substring(0, old[i].index); tail = next.substring(new[j].index); anchor = cut
                return
            }
        }
        carried = shown.substring(0, cut); tail = next; anchor = cut
    }

    private class Letter(val index: Int, val char: Char)

    private fun letters(text: String): List<Letter> =
        text.withIndex().filter { it.value.isLetterOrDigit() }.map { Letter(it.index, it.value.lowercaseChar()) }

    
    private fun midWord(text: String, index: Int): Boolean = index > 0 && latin(text[index]) && latin(text[index - 1])

    private fun latin(c: Char) = c.code < 128 && c.isLetterOrDigit()

    companion object {
        
        const val LOOK = 12

        
        const val HOLD = 8

        
        const val REACH = 12

        
        const val RUN = 2

        
        const val SLACK = 2

        private val SHIFTS = (-SLACK..SLACK).sortedBy { abs(it) }
    }
}
