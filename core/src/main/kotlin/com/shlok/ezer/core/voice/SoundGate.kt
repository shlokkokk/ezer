package com.shlok.ezer.core.voice

/**
 * Lets only sound through that stands out from the room. In a quiet room the model does not run, which is most of the
 * battery. [before] chunks are kept, so the first sound of the phrase is not cut off.
 */
class SoundGate(private val before: Int = 5, private val after: Int = 12) {
    private val kept = ArrayDeque<ShortArray>()
    private var floor = START_FLOOR
    private var open = 0

    /** What the model should hear now, oldest first. */
    fun pass(chunk: ShortArray): List<ShortArray> {
        val loud = level(chunk)
        val speech = loud > maxOf(floor * ABOVE, QUIETEST)
        // Rises slowly and falls fast, so talking does not become the new silence.
        floor += (loud - floor) * if (loud < floor) FALL else RISE
        if (speech) open = after else if (open > 0) open--
        if (open == 0) {
            kept.addLast(chunk.copyOf())
            if (kept.size > before) kept.removeFirst()
            return emptyList()
        }
        return (kept.toList() + listOf(chunk)).also { kept.clear() }
    }

    private companion object {
        const val START_FLOOR = 100.0
        const val QUIETEST = 30.0
        const val ABOVE = 1.5
        const val RISE = 0.01
        const val FALL = 0.2
    }
}

/** Brings speech from far away or from a quiet microphone to the loudness the keyword model knows. */
class Loudness {
    private var top = 0.0

    fun pass(chunks: List<ShortArray>): List<FloatArray> {
        for (chunk in chunks) top = maxOf(level(chunk), top * FADES)
        val gain = (FULL / maxOf(top, 1.0)).coerceIn(1.0, MOST)
        return chunks.map { c -> FloatArray(c.size) { (c[it] * gain / 32_768).coerceIn(-1.0, 1.0).toFloat() } }
    }

    private companion object {
        const val FADES = 0.985
        const val FULL = 2_500.0
        const val MOST = 24.0
    }
}

private fun level(chunk: ShortArray): Double =
    if (chunk.isEmpty()) 0.0 else kotlin.math.sqrt(chunk.sumOf { it.toDouble() * it } / chunk.size)
