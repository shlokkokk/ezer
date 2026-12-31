package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.TriggerDefinition
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

private const val DAY_MINUTES = 1440

/** Long enough for a weekly window that falls into a clock change on its next day. */
private const val DAYS_SEARCHED = 21L

const val DEEPSEEK_OFF_PEAK_ZONE = "UTC"

/** Recognised in saved plans by being exactly this list. */
val DEEPSEEK_OFF_PEAK_WINDOWS: List<ExecutionWindow> = listOf(0 to 60, 240 to 360, 600 to DAY_MINUTES)
    .map { (start, end) -> ExecutionWindow(start, end, listOf(1, 2, 3, 4, 5)) } + ExecutionWindow(0, DAY_MINUTES, listOf(6, 7))

fun isValidExecutionWindow(window: ExecutionWindow): Boolean = window.startMinute in 0 until DAY_MINUTES && window.endMinute in 0..DAY_MINUTES &&
    window.startMinute != window.endMinute && window.days.all { it in 1..7 } && window.days == window.days.distinct().sorted()

/** [atMs] when a window is open then, otherwise the next opening. */
fun nextExecutionWindowAt(windows: List<ExecutionWindow>, zone: String, atMs: Long): Long {
    require(windows.isNotEmpty() && windows.all(::isValidExecutionWindow)) { "invalid execution windows" }
    val place = ZoneId.of(zone)
    val today = Instant.ofEpochMilli(atMs).atZone(place).toLocalDate()
    return (-1..DAYS_SEARCHED).firstNotNullOfOrNull { offset ->
        val date = today.plusDays(offset)
        windows.filter { it.days.isEmpty() || date.dayOfWeek.value in it.days }.mapNotNull { it.openingOn(date, place, atMs) }.minOrNull()
    } ?: error("no opening")
}

/** The first open moment from [atMs] on in the window that opens on [date]. A window without length on that day does not open. */
private fun ExecutionWindow.openingOn(date: LocalDate, zone: ZoneId, atMs: Long): Long? {
    val start = minuteOn(date, startMinute, zone)
    val end = if (endMinute < startMinute) minuteOn(date.plusDays(1), endMinute, zone) else minuteOn(date, endMinute, zone)
    return maxOf(start, atMs).takeIf { it < end }
}

private fun minuteOn(date: LocalDate, minute: Int, zone: ZoneId): Long = when (minute) {
    0 -> date.atStartOfDay(zone).toInstant().toEpochMilli()
    DAY_MINUTES -> minuteOn(date.plusDays(1), 0, zone)
    else -> momentOf(date, LocalTime.of(minute / 60, minute % 60), zone)
}

/** Only the end may be `24:00`. */
fun customExecutionWindow(start: String, end: String): ExecutionWindow {
    val window = ExecutionWindow(minuteOf(start), if (end.trim() == "24:00") DAY_MINUTES else minuteOf(end))
    require(window.startMinute != window.endMinute) { "start and end are the same" }
    return window
}

private fun minuteOf(clock: String): Int = clockOf(clock).toSecondOfDay() / 60

fun formatExecutionWindowMinute(minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)

/** Whether the plan waits for a window. A reminder costs nothing and never waits. */
internal val TriggerDefinition.hasWindow: Boolean get() = executionWindows.isNotEmpty() && reminderText == null

/** The first moment from [atMs] on at which the plan may run, or null when there is none. */
internal fun TriggerDefinition.opensAt(atMs: Long): Long? =
    if (!hasWindow) atMs else runCatching { nextExecutionWindowAt(executionWindows, executionWindowZone.orEmpty(), atMs) }.getOrNull()
