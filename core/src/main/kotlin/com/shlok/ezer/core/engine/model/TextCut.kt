package com.shlok.ezer.core.engine.model

/** The first [max] characters at most, without half a surrogate pair at the end. */
fun String.takeWhole(max: Int): String = substring(0, wholeEnd(0, max))

/** Where a piece of at most [max] characters that starts at [from] ends. */
fun String.wholeEnd(from: Int, max: Int): Int {
    val start = from.coerceIn(0, length)
    val end = minOf(length.toLong(), start + max.coerceAtLeast(0).toLong()).toInt()
    return if (end > start && splits(end)) end - 1 else end
}

/** The last [max] characters at most, without half a surrogate pair at the start. */
fun String.takeLastWhole(max: Int): String {
    val start = (length.toLong() - max.coerceAtLeast(0)).coerceAtLeast(0).toInt()
    return substring(if (splits(start)) start + 1 else start)
}

private fun String.splits(at: Int) = at in 1 until length && this[at - 1].isHighSurrogate() && this[at].isLowSurrogate()
