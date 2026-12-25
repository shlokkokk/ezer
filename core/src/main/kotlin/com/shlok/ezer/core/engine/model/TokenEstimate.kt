package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import kotlin.math.ceil

/** A guess of how many tokens something takes. No service counts the same way, so [calibrated] learns from what it says. */
object TokenEstimate {
    const val PIXELS_PER_TOKEN = 750.0
    const val MIN_SCALE = 0.5
    const val MAX_SCALE = 3.0
    private const val UNKNOWN_IMAGE = 1_000
    private const val PER_WIDE = 3
    private const val PER_OTHER = 1
    private const val PARTS = 4

    fun image(width: Int, height: Int): Int = if (width <= 0 || height <= 0) UNKNOWN_IMAGE else ceil(width.toDouble() * height / PIXELS_PER_TOKEN).toInt()

    fun of(messages: List<Message>): Int = whole(messages.sumOf { message -> message.parts.sumOf(::quarters) })
    fun of(part: Part): Int = whole(quarters(part))
    fun of(text: String): Int = whole(quarters(text))

    /** Counting goes in quarters, so that many small texts are not rounded up one by one. */
    private fun quarters(part: Part): Long = when (part) {
        is Part.Text -> quarters(part.text)
        is Part.Image -> image(part.width, part.height).toLong() * PARTS
        is Part.ToolCall -> quarters(part.name) + quarters(part.argsJson)
        is Part.ToolResult -> quarters(part.content)
        is Part.Thinking -> quarters(part.text)
    }

    private fun quarters(text: String): Long {
        var sum = 0L
        text.eachLetter { _, letter -> sum += quarters(letter); true }
        return sum
    }

    private fun whole(quarters: Long) = ((quarters + PARTS - 1) / PARTS).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** What the service counted, as a factor of the guess. */
    fun calibrated(previous: Double?, estimated: Int, actual: Int): Double {
        if (estimated <= 0 || actual <= 0) return previous ?: 1.0
        val seen = actual.toDouble() / estimated
        return (if (previous == null) seen else previous * 0.7 + seen * 0.3).coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /** As much of [text] as fits together with [hint]. */
    fun clip(text: String, maxTokens: Int, hint: String = "…"): String {
        if (of(text) <= maxTokens) return text
        var left = (maxTokens.toLong() - of(hint)) * PARTS
        if (left < 0) return ""
        var end = 0
        text.eachLetter { at, letter ->
            left -= quarters(letter)
            end = at
            left >= 0
        }
        return text.substring(0, end) + hint
    }

    private fun quarters(letter: Int) = if (isWide(letter)) PER_WIDE else PER_OTHER

    /** Gives each letter and where it starts, as long as [take] wants more. A letter can be two characters. */
    private inline fun String.eachLetter(take: (at: Int, letter: Int) -> Boolean) {
        var at = 0
        while (at < length) {
            val letter = codePointAt(at)
            if (!take(at, letter)) return
            at += Character.charCount(letter)
        }
    }
}

internal fun isEastAsian(letter: Int): Boolean = letter >= 0x1100 && Character.UnicodeScript.of(letter) in EAST_ASIAN

/** Also the punctuation and the wide forms that go with these languages. */
private fun isWide(letter: Int) = letter in 0x3000..0x303F || letter in 0xFF00..0xFFEF || isEastAsian(letter)
private val EAST_ASIAN = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL)
