package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.SystemActionResult
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Whether an alarm that was handed to the clock app is there. Android only tells which alarm rings next. */
internal object AlarmCheck {
    enum class Status(val wire: String) { VERIFIED("verified"), EARLIER_FIRST("earlier_alarm_first"), NOT_SEEN("not_seen"), UNKNOWN("unknown") }

    /** [days]: 1 is Sunday, as in the calendar of Android. None: it rings once. */
    fun of(hour: Int, minute: Int, res: SystemActionResult, zone: ZoneId = ZoneId.systemDefault(), nowMs: Long = System.currentTimeMillis(), days: List<Int> = emptyList()): Status {
        if (res.result !is ActionResult.Ok || !res.alarmReadable) return Status.UNKNOWN
        val next = res.nextAlarmAfter?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: return Status.NOT_SEEN
        if (next.hour == hour && next.minute == minute) return Status.VERIFIED
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val wanted = (0L..7L).map { now.toLocalDate().plusDays(it).atTime(hour, minute).atZone(zone) }
            .firstOrNull { it.isAfter(now) && (days.isEmpty() || it.dayOfWeek.value % 7 + 1 in days) }
        return if (wanted != null && next.isBefore(wanted)) Status.EARLIER_FIRST else Status.NOT_SEEN
    }
}

internal object CalendarTime {
    private const val HOUR_MS = 3_600_000L
    private val SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** Null: not a time in the expected form. [utcAllDay]: the calendar store keeps whole days in UTC, the calendar's own screen takes them as local. */
    fun parse(text: String, allDay: Boolean, zone: ZoneId, utcAllDay: Boolean = false): Long? = try {
        val t = text.trim()
        when {
            allDay -> LocalDate.parse(t).atStartOfDay(if (utcAllDay) ZoneOffset.UTC else zone).toInstant()
            t.length > 16 && (t.endsWith('Z') || t.lastIndexOfAny(charArrayOf('+', '-')) > 10) -> OffsetDateTime.parse(t).toInstant()
            else -> LocalDateTime.parse(t).atZone(zone).toInstant()
        }.toEpochMilli()
    } catch (_: DateTimeException) { null }

    fun defaultEnd(beginMs: Long, allDay: Boolean): Long = beginMs + if (allDay) 24 * HOUR_MS else HOUR_MS

    fun local(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochMilli(ms).atZone(zone).format(SHOWN)
}
