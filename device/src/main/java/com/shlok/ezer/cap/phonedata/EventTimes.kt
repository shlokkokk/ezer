package com.shlok.ezer.cap.phonedata

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** When an event is. The calendar keeps an all-day event as whole days in UTC, wherever the phone is. */
internal data class EventTimes(val start: Long, val end: Long, val allDay: Boolean) {
    companion object {
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR

        /**
         * The times after a change, or null when the change is not about time or a new event has no start.
         * What is not mentioned stays: a moved event keeps its length, and an all-day event stays all-day.
         * [start] and [end] are moments on this phone, also for an all-day event.
         */
        fun changed(old: EventTimes?, start: Long?, end: Long?, allDay: Boolean?, zone: ZoneId = ZoneId.systemDefault()): EventTimes? {
            if (start == null && end == null && (allDay == null || allDay == old?.allDay)) return null
            val days = allDay ?: old?.allDay ?: false
            fun stored(ms: Long) = if (days) day(ms, zone, ZoneOffset.UTC) else ms
            val from = start?.let(::stored) ?: when {
                old == null -> return null
                old.allDay == days -> old.start
                days -> day(old.start, zone, ZoneOffset.UTC)
                else -> day(old.start, ZoneOffset.UTC, zone)
            }
            val shortest = if (days) DAY else HOUR
            val length = if (old != null && old.allDay == days && old.end > old.start) old.end - old.start else shortest
            val until = end?.let(::stored) ?: if (start == null && old != null && old.allDay == days && old.end > old.start) old.end else from + length
            return EventTimes(from, if (days) maxOf(until, from + DAY) else maxOf(until, from), days)
        }

        /** Milliseconds of a calendar length such as `P3600S`, `PT1H30M`, `P1D` or `P2W`; null when it is none. */
        fun length(text: String): Long? {
            val m = LENGTH.matchEntire(text.trim()) ?: return null
            return m.groupValues.drop(1).zip(UNITS).sumOf { (n, unit) -> (n.toLongOrNull() ?: 0) * unit }.takeIf { it > 0 }
        }

        private val LENGTH = Regex("""\+?P(?:(\d+)W)?(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""")
        private val UNITS = listOf(7 * DAY, DAY, HOUR, 60_000L, 1_000L)

        /** Midnight in [to] of the date that [ms] is on in [from]. */
        private fun day(ms: Long, from: ZoneId, to: ZoneId): Long =
            Instant.ofEpochMilli(ms).atZone(from).toLocalDate().atStartOfDay(to).toInstant().toEpochMilli()
    }
}
