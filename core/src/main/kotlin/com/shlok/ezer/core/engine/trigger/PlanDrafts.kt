package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.trigger.TriggerDefinition
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

internal const val MINUTE_MS = 60_000L

fun newPlanDraft(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): PlanDraft {
    val first = inOneHour(nowMs, zone)
    return PlanDraft(content = "", firstAt = "", zone = zone.id, weekdays = setOf(first.dayOfWeek.value)).startingAt(first)
}

private fun inOneHour(nowMs: Long, zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(nowMs).atZone(zone).plusHours(1).truncatedTo(ChronoUnit.MINUTES)

/** The exact moment goes along when the text alone would mean the other of the two in a repeated hour. */
private fun PlanDraft.startingAt(first: ZonedDateTime): PlanDraft {
    val text = formatPlanEditorTime(first.toLocalDateTime())
    return copy(firstAt = text, copiedFirstAt = first.takeIf { it.toLocalDateTime().atZone(it.zone).toInstant() != it.toInstant() })
}

/** The plan as the editor shows it. A time zone or clock this phone does not know stays as it is, so that it can be corrected. */
fun TriggerDefinition.toPlanDraft(): PlanDraft {
    val phone = ZoneId.systemDefault().id
    val mode = shownWindow()
    val zone = calendarZone ?: executionWindowZone.takeIf { mode == PlanExecutionWindow.Custom } ?: phone
    val standard = PlanDraft(content = reminderText ?: goal, firstAt = formatPlanEditorTime(nextAtMs, readableZone(zone)), zone = zone)
    val window = executionWindows.firstOrNull().takeIf { mode == PlanExecutionWindow.Custom }
    return standard.copy(
        reminder = reminderText != null,
        condition = conditionGoal.orEmpty(),
        repeat = when {
            calendarTime != null -> if (calendarDays.isEmpty()) PlanRepeat.Daily else PlanRepeat.Weekly
            intervalMs != null -> PlanRepeat.Interval
            else -> PlanRepeat.Once
        },
        intervalMinutes = intervalMs?.let(::shownMinutes) ?: standard.intervalMinutes,
        clock = clocks.joinToString(", ").ifEmpty { standard.clock },
        executionZone = executionWindowZone.takeIf { window != null } ?: zone,
        weekdays = calendarDays.toSet(),
        whenIdle = idleOnly, enabled = enabled, notifyWhen = notifyWhen,
        cooldownMinutes = cooldownMs?.let(::shownMinutes).orEmpty(),
        executionWindow = mode,
        windowStart = window?.let { formatExecutionWindowMinute(it.startMinute) } ?: standard.windowStart,
        windowEnd = window?.let { formatExecutionWindowMinute(it.endMinute) } ?: standard.windowEnd,
        preauthorizedCallNumber = preauthorizedCallNumber.orEmpty(),
        people = people, openPeople = openPeople, sendsAllowed = sendsAllowed,
    )
}

internal fun shownMinutes(ms: Long): String = (ms / MINUTE_MS).toString()

private fun readableZone(zone: String): String = if (runCatching { ZoneId.of(zone) }.isSuccess) zone else ZoneId.systemDefault().id

private fun TriggerDefinition.shownWindow(): PlanExecutionWindow = when {
    !hasWindow -> PlanExecutionWindow.Anytime
    isOffPeak(executionWindowZone, executionWindows) -> PlanExecutionWindow.DeepSeekOffPeak
    else -> PlanExecutionWindow.Custom
}

internal fun isOffPeak(zone: String?, windows: List<ExecutionWindow>): Boolean = zone == DEEPSEEK_OFF_PEAK_ZONE && windows == DEEPSEEK_OFF_PEAK_WINDOWS

/** A new plan that does the same. It is on, and its first time is ahead. */
fun TriggerDefinition.toCopyPlanDraft(nowMs: Long): PlanDraft {
    val draft = toPlanDraft().copy(enabled = true)
    if (calendarTime != null) return draft
    val zone = ZoneId.of(draft.zone)
    if (intervalMs == null && nextAtMs <= nowMs) return draft.startingAt(inOneHour(nowMs, zone))
    val next = if (nextAtMs > nowMs) nextAtMs else dueAfter(nowMs) ?: nextAtMs
    // The editor only knows whole minutes. Rounded down, the time could be over already.
    val minute = if (next % MINUTE_MS == 0L) next else plusOrMax(next - next % MINUTE_MS, 1, MINUTE_MS)
    return draft.startingAt(Instant.ofEpochMilli(minute).atZone(zone))
}
