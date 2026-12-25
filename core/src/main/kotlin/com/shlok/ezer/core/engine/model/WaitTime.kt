package com.shlok.ezer.core.engine.model

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** How long the service asks to wait: seconds or a date in the header, else a time in the text. */
internal object WaitTime {
    fun of(header: String?, text: String, now: Long): Long? =
        (header?.trim()?.takeIf { it.isNotEmpty() }?.let { number(it) ?: date(it, now) } ?: inText(text))?.coerceIn(0, MAX_MS)

    private fun number(text: String): Long? = if (SECONDS.matches(text)) (text.toDouble() * 1_000).toLong() else null

    private fun date(text: String, now: Long): Long? {
        val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
        return format.parse(text, ParsePosition(0))?.let { it.time - now }
    }

    private fun inText(text: String): Long? {
        val times = PHRASE.find(text)?.groupValues?.get(1) ?: return null
        return TIME.findAll(times).sumOf { time ->
            val (count, unit) = time.destructured
            count.toDouble() * when {
                unit.startsWith("ms", true) || unit.startsWith("milli", true) -> 1
                unit.startsWith("m", true) -> 60_000
                unit.startsWith("h", true) -> 3_600_000
                else -> 1_000
            }
        }.toLong()
    }

    private const val MAX_MS = 24 * 3_600_000L
    private const val ONE = """(\d{1,9}(?:\.\d{1,9})?)\s*(milliseconds?|ms|minutes?|mins?|m|hours?|hrs?|h|seconds?|secs?|s)?(?![a-z])"""
    private val SECONDS = Regex("""\d{1,9}(\.\d{1,9})?""")
    private val TIME = Regex(ONE, RegexOption.IGNORE_CASE)
    private val PHRASE = Regex("""\b(?:try again in|retry after|retry in|wait(?: for)?)\s+((?:$ONE\s*){1,4})""", RegexOption.IGNORE_CASE)
}
