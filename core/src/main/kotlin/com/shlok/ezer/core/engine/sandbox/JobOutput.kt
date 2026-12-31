package com.shlok.ezer.core.engine.sandbox

/** What a background job printed. Only the last [keep] bytes stay, positions count from its first byte. */
internal class JobOutput(private val keep: Int = 1 shl 20) {
    private val ring = ByteArray(keep)
    private var end = 0L
    private var closed = false

    /** [skipped]: bytes that were asked for but are gone. [more]: there is something after [next] already. */
    class Piece(val text: String, val skipped: Long, val next: Long, val more: Boolean, val closed: Boolean)

    val size: Long @Synchronized get() = end

    @Synchronized fun add(bytes: ByteArray, count: Int = bytes.size) {
        for (i in maxOf(0, count - keep) until count) ring[((end + i) % keep).toInt()] = bytes[i]
        end += count
    }

    @Synchronized fun close() { closed = true }

    @Synchronized fun hasMoreThan(offset: Long): Boolean = closed || end > offset

    /** Whole characters only: a cut one waits for its rest, unless nothing comes any more. */
    @Synchronized fun read(offset: Long, limit: Int): Piece {
        val oldest = maxOf(0, end - keep)
        val asked = offset.coerceIn(0, end)
        var from = maxOf(asked, oldest)
        if (from > 0) repeat(MAX_TAIL) { if (from < end && at(from).isTail()) from++ }
        var to = minOf(end, from + maxOf(limit, MAX_TAIL + 1))
        if (to < end || !closed) to = wholeEnd(from, to)
        val bytes = ByteArray((to - from).toInt()) { at(from + it) }
        return Piece(String(bytes, Charsets.UTF_8), maxOf(0, oldest - asked), to, to < end, closed)
    }

    private fun at(position: Long) = ring[(position % keep).toInt()]

    private fun wholeEnd(from: Long, to: Long): Long {
        val last = ByteArray(minOf(to - from, 4L).toInt()) { at(to - minOf(to - from, 4L) + it) }
        return to - last.size + wholeCharacters(last, last.size)
    }

    private fun Byte.isTail() = toInt() and 0xC0 == 0x80

    private companion object {
        const val MAX_TAIL = 3
    }
}
