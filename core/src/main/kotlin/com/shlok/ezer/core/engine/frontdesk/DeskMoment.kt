package com.shlok.ezer.core.engine.frontdesk

import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One saved schedule of the user, as far as the front desk has to know it to talk about it. */
data class DeskSchedule(val title: String, val nextAtMs: Long, val on: Boolean, val repeats: Boolean, val here: Boolean)

private const val MAX_SCHEDULES = 12
private const val MAX_SCHEDULE_TITLE = 120
private val STAMP = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm", Locale.ENGLISH)

/** The background with what no conversation contains: the time it is now and the schedules that wait. */
fun DeskBackground.atMoment(
    now: () -> Long,
    zone: () -> ZoneId = ZoneId::systemDefault,
    schedules: suspend () -> List<DeskSchedule> = { emptyList() },
): DeskBackground = DeskBackground { text ->
    val at = zone()
    // A plan file that cannot be read must not take the time away from the reply.
    val plans = try { schedules() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    listOfNotNull(
        "Now: " + STAMP.format(Instant.ofEpochMilli(now()).atZone(at)) + " (" + at.id + ")",
        renderSchedules(plans, at),
        render(text),
    ).joinToString("\n\n")
}

private fun renderSchedules(all: List<DeskSchedule>, zone: ZoneId): String? {
    if (all.isEmpty()) return null
    val shown = all.sortedWith(compareByDescending<DeskSchedule> { it.here }.thenByDescending { it.on }.thenBy { it.nextAtMs }).take(MAX_SCHEDULES)
    return buildString {
        append("Schedules set (not running now):")
        shown.forEach { plan ->
            append("\n- ").append(plan.title.replace('\n', ' ').trim().take(MAX_SCHEDULE_TITLE))
            append(if (plan.on) "; next " + STAMP.format(Instant.ofEpochMilli(plan.nextAtMs).atZone(zone)) else "; paused")
            if (plan.repeats) append("; repeats")
            if (plan.here) append("; set in this conversation")
        }
        if (all.size > shown.size) append("\n- and ").append(all.size - shown.size).append(" more")
    }
}
