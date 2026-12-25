package com.shlok.ezer.core.engine.trigger

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val CLOCK_SEPARATORS = Regex("[,;\\u060C\\r\\n]")

/** [text] as a clock with whole minutes. Throws an [IllegalArgumentException] or the java.time exception. */
internal fun clockOf(text: String): LocalTime =
    LocalTime.parse(text.trim()).also { require(it.second == 0 && it.nano == 0) { "a clock has whole minutes" } }

fun formatPlanClock(time: LocalTime): String = time.format(CLOCK)

/** `HH:mm`, without duplicates, earliest first. */
fun normalizedCalendarTimes(times: List<String>): List<String> {
    require(times.isNotEmpty()) { "at least one clock is needed" }
    return times.map(::clockOf).distinct().sorted().map(::formatPlanClock)
}

/** The clocks somebody typed, or null when one of them cannot be read. Never a partial list. */
fun planClockEntries(text: String): List<LocalTime>? =
    runCatching { normalizedCalendarTimes(text.replace("\r\n", "\n").split(CLOCK_SEPARATORS)).map(LocalTime::parse) }.getOrNull()

fun normalizedClockText(times: List<LocalTime>): String =
    if (times.isEmpty()) "" else normalizedCalendarTimes(times.map(::formatPlanClock)).joinToString(", ")

fun nextCalendarAt(time: String, zone: String, days: List<Int>, afterMs: Long): Long = nextCalendarAt(listOf(time), zone, days, afterMs)

/**
 * The first moment after [afterMs] at one of the clocks on an allowed day (1 = Monday, none = every day). A clock the day does not have
 * moves forward by the gap; of a clock the day has twice only the first counts.
 */
fun nextCalendarAt(times: List<String>, zone: String, days: List<Int>, afterMs: Long): Long {
    require(times.isNotEmpty()) { "at least one clock is needed" }
    val place = ZoneId.of(zone)
    val clocks = times.map(::clockOf)
    val today = Instant.ofEpochMilli(afterMs).atZone(place).toLocalDate()
    // Yesterday counts too: a gap around midnight can move its clock into today.
    for (offset in -1L..DAYS_AHEAD) {
        val date = today.plusDays(offset)
        if (days.isNotEmpty() && date.dayOfWeek.value !in days) continue
        clocks.map { momentOf(date, it, place) }.filter { it > afterMs }.minOrNull()?.let { return it }
    }
    error("no matching day")
}

internal fun momentOf(date: LocalDate, clock: LocalTime, zone: ZoneId): Long = date.atTime(clock).atZone(zone).toInstant().toEpochMilli()

private const val DAYS_AHEAD = 8L
