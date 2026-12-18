package com.shlok.ezer.i18n

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

object ClockFormat {
    
    @Volatile
    var uses24Hour: () -> Boolean = { true }

    
    fun timePattern(locale: Locale, use24Hour: Boolean, withSeconds: Boolean = false): String {
        val base = DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT, IsoChronology.INSTANCE, locale)
        val hasDayPeriod = unquoted(base).any { it in DAY_PERIOD }
        val out = StringBuilder()
        var quoted = false
        var i = 0
        while (i < base.length) {
            val ch = base[i]
            if (ch == '\'') {
                quoted = !quoted
                out.append(ch)
                i++
                continue
            }
            if (quoted) {
                out.append(ch)
                i++
                continue
            }
            var j = i
            while (j < base.length && base[j] == ch) j++
            when (ch) {
                in HOURS -> out.append(
                    when {
                        use24Hour -> "HH"
                        (ch == 'h' || ch == 'K') && j - i >= 2 -> "hh"
                        else -> "h"
                    },
                )
                in DAY_PERIOD -> if (!use24Hour) out.append('a')
                'm' -> out.append(base, i, j).append(if (withSeconds) ":ss" else "")
                else -> out.append(base, i, j)
            }
            i = j
        }
        val pattern = out.toString().trim { it.isWhitespace() || Character.isSpaceChar(it) }
        return when {
            use24Hour || hasDayPeriod -> pattern
            dayPeriodLeads(locale) -> "a$pattern"
            else -> "$pattern a"
        }
    }

    fun formatTime(time: LocalTime, use24Hour: Boolean, locale: Locale, withSeconds: Boolean = false): String =
        DateTimeFormatter.ofPattern(timePattern(locale, use24Hour, withSeconds), locale).format(time)

    
    fun clock(atMs: Long, zone: ZoneId = ZoneId.systemDefault(), withSeconds: Boolean = false): String =
        formatTime(Instant.ofEpochMilli(atMs).atZone(zone).toLocalTime(), uses24Hour(), uiLocale(), withSeconds)

    
    fun dateTime(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "${DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))} ${clock(atMs, zone)}"

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val HOURS = setOf('h', 'H', 'k', 'K')
    private val DAY_PERIOD = setOf('a', 'b', 'B')

    
    private fun dayPeriodLeads(locale: Locale) = locale.language in setOf("zh", "ja", "ko")

    internal fun unquoted(pattern: String): String =
        pattern.split('\'').filterIndexed { i, _ -> i % 2 == 0 }.joinToString("")
}
