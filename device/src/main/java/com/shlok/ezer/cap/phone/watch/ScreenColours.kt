package com.shlok.ezer.cap.phone.watch

import kotlin.math.abs

/** What one small picture of the screen looked like, in three numbers. The picture itself is not kept. */
internal data class ScreenColours(val atMs: Long, val main: Int, val share: Int, val average: Int) {
    fun line(): String = "$atMs ${hex(main)} $share ${hex(average)}"

    companion object {
        private const val BITS = 4
        private const val BINS = 1 shl (3 * BITS)

        /** [rgb] holds three bytes per point. */
        fun of(atMs: Long, rgb: ByteArray): ScreenColours {
            val points = rgb.size / 3
            require(points > 0)
            val counts = IntArray(BINS)
            val sums = LongArray(3)
            for (p in 0 until points) {
                counts[bin(rgb, p)]++
                for (c in 0..2) sums[c] += part(rgb, p, c)
            }
            val top = counts.indices.maxBy { counts[it] }
            val topSums = LongArray(3)
            for (p in 0 until points) if (bin(rgb, p) == top) for (c in 0..2) topSums[c] += part(rgb, p, c)
            return ScreenColours(atMs, colour(topSums, counts[top]), counts[top] * 100 / points, colour(sums, points))
        }

        fun parse(line: String): ScreenColours? {
            val parts = line.trim().split(' ')
            if (parts.size != 4) return null
            return ScreenColours(
                parts[0].toLongOrNull() ?: return null, parts[1].removePrefix("#").toIntOrNull(16) ?: return null,
                parts[2].toIntOrNull() ?: return null, parts[3].removePrefix("#").toIntOrNull(16) ?: return null,
            )
        }

        fun hex(colour: Int): String = "#" + colour.toString(16).padStart(6, '0')

        /** The largest difference between two colours in red, green or blue. */
        fun apart(a: Int, b: Int): Int = maxOf(abs((a shr 16) - (b shr 16)), abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255)))

        private fun part(rgb: ByteArray, point: Int, c: Int): Int = rgb[point * 3 + c].toInt() and 255

        private fun bin(rgb: ByteArray, p: Int): Int =
            (part(rgb, p, 0) shr (8 - BITS) shl (2 * BITS)) or (part(rgb, p, 1) shr (8 - BITS) shl BITS) or (part(rgb, p, 2) shr (8 - BITS))

        private fun colour(sums: LongArray, n: Int): Int = ((sums[0] / n).toInt() shl 16) or ((sums[1] / n).toInt() shl 8) or (sums[2] / n).toInt()
    }
}

/** Turns the colours of the screen into sentences, and names a flash: one colour over nearly everything that is soon gone again. */
internal class ColourStory {
    data class Note(val atMs: Long, val text: String, val flash: Boolean = false)

    private var cover: ScreenColours? = null
    private var told: ScreenColours? = null
    private var notes = 0

    fun add(now: ScreenColours): List<Note> = buildList {
        val was = cover
        val covers = now.share >= COVER_SHARE
        val same = was != null && covers && ScreenColours.apart(was.main, now.main) <= SAME
        if (was != null && !same) {
            val ms = now.atMs - was.atMs
            val flash = told != null && was.atMs != firstAt && ms <= FLASH_MS
            add(Note(now.atMs, "${if (flash) "FLASH: " else ""}${ScreenColours.hex(was.main)} covered the screen for $ms ms", flash))
            cover = null
        }
        if (covers && !same) {
            cover = now
            add(Note(now.atMs, "${ScreenColours.hex(now.main)} covers ${now.share}% of the screen"))
        }
        val last = told
        if (last == null) firstAt = now.atMs
        if (last == null || ScreenColours.apart(last.average, now.average) >= CHANGE) {
            told = now
            add(Note(now.atMs, "the screen shows mostly ${ScreenColours.hex(now.main)} (${now.share}%), ${ScreenColours.hex(now.average)} on average"))
        }
    }.filter { it.flash || notes++ < NOTES_MAX }

    /** A colour that was there from the first picture on is the page that was open, not a flash. */
    private var firstAt = -1L

    private companion object {
        const val COVER_SHARE = 88
        const val SAME = 10
        const val CHANGE = 14
        const val FLASH_MS = 1_500L
        const val NOTES_MAX = 600
    }
}
