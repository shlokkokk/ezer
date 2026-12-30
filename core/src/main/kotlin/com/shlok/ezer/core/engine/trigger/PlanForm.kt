package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.trigger.PlanValidation
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSource
import java.time.ZoneId

private const val REMINDER_MAX = 2_000
private const val TASK_MAX = 4_000
private const val CONDITION_MAX = 2_000
private const val MINUTES_MAX = 525_600L

/**
 * The plan a filled in draft stands for. Throws a [PlanValidationException] with the first thing that is wrong. With [original] it is an
 * edit: what the draft does not show, or shows only roughly, stays exactly as it was.
 */
fun editedTrigger(
    draft: PlanDraft, original: TriggerDefinition?, newId: String, newThreadId: String, nowMs: Long,
    source: TriggerSource = TriggerSource.User, preserveFutureCalendarStart: Boolean = true,
): TriggerDefinition = PlanForm(draft, original, nowMs).plan(newId, newThreadId, source, preserveFutureCalendarStart)

private class PlanForm(private val draft: PlanDraft, private val original: TriggerDefinition?, private val nowMs: Long) {
    private class Timing(val nextAtMs: Long, val intervalMs: Long? = null, val clocks: List<String> = emptyList(), val days: List<Int> = emptyList())
    private class Window(val zone: String?, val windows: List<ExecutionWindow>)

    private val shown = original?.toPlanDraft()

    fun plan(newId: String, newThreadId: String, source: TriggerSource, keepStart: Boolean): TriggerDefinition {
        val content = draft.content.trim()
        check(content.isNotEmpty(), PlanValidation.MissingContent)
        check(content.length <= if (draft.reminder) REMINDER_MAX else TASK_MAX, PlanValidation.ContentTooLong)
        val condition = draft.condition.trim().ifEmpty { null }
        check((condition?.length ?: 0) <= CONDITION_MAX, PlanValidation.ConditionTooLong)
        check(condition == null || !draft.reminder, PlanValidation.ReminderWithCondition)
        val zone = zone(draft.zone, PlanValidation.InvalidZone)
        val window = window()
        val timing = when (draft.repeat) {
            PlanRepeat.Once, PlanRepeat.Interval -> fromFirstTime(zone)
            PlanRepeat.Daily, PlanRepeat.Weekly -> byCalendar(zone, window, keepStart)
        }
        val cooldown = if (condition == null || draft.cooldownMinutes.isBlank()) null
            else minutes(draft.cooldownMinutes, shown?.cooldownMinutes, original?.cooldownMs, PlanValidation.InvalidCooldown)
        val call = if (draft.reminder || draft.preauthorizedCallNumber.isBlank()) null
            else normalizedCallNumbers(draft.preauthorizedCallNumber) ?: fail(PlanValidation.InvalidCallNumber)
        val base = original ?: TriggerDefinition(newId, newThreadId, content, timing.nextAtMs, source = source)
        return base.copy(
            goal = content, reminderText = content.takeIf { draft.reminder }, conditionGoal = condition,
            enabled = draft.enabled, idleOnly = draft.whenIdle,
            nextAtMs = timing.nextAtMs, intervalMs = timing.intervalMs,
            calendarTime = timing.clocks.firstOrNull(), calendarTimes = timing.clocks.takeIf { it.size > 1 }.orEmpty(),
            calendarZone = zone.id.takeIf { timing.clocks.isNotEmpty() }, calendarDays = timing.days,
            notifyWhen = draft.notifyWhen, cooldownMs = cooldown,
            executionWindowZone = window.zone, executionWindows = window.windows, preauthorizedCallNumber = call,
            people = if (draft.reminder) emptyList() else draft.people,
            openPeople = if (draft.reminder) emptyList() else draft.openPeople,
            sendsAllowed = draft.sendsAllowed && !draft.reminder && draft.people.isNotEmpty(),
        ).withHistoryOf(original)
    }

    private fun window(): Window = when {
        draft.reminder || draft.executionWindow == PlanExecutionWindow.Anytime -> Window(null, emptyList())
        draft.executionWindow == PlanExecutionWindow.DeepSeekOffPeak -> Window(DEEPSEEK_OFF_PEAK_ZONE, DEEPSEEK_OFF_PEAK_WINDOWS)
        else -> {
            val zone = zone(draft.executionZone, PlanValidation.InvalidExecutionWindow).id
            val window = runCatching { customExecutionWindow(draft.windowStart, draft.windowEnd) }.getOrNull() ?: fail(PlanValidation.InvalidExecutionWindow)
            // The draft shows only the first window and no days.
            val same = original?.takeIf { shown?.executionWindow == PlanExecutionWindow.Custom && it.executionWindowZone == zone }
                ?.executionWindows?.takeIf { it.first().copy(days = emptyList()) == window }
            Window(zone, same ?: listOf(window))
        }
    }

    private fun fromFirstTime(zone: ZoneId): Timing {
        val sameTime = original?.takeIf { it.calendarTime == null && shown?.zone == zone.id && shown?.firstAt == draft.firstAt.trim() }?.nextAtMs
        val copied = draft.copiedFirstAt?.takeIf { it.zone == zone && formatPlanEditorTime(it.toLocalDateTime()) == draft.firstAt.trim() }
        val at = sameTime ?: copied?.toInstant()?.toEpochMilli() ?: momentOfEditorTime(draft.firstAt, zone) ?: fail(PlanValidation.InvalidFirstTime)
        val interval = if (draft.repeat == PlanRepeat.Once) null
            else minutes(draft.intervalMinutes, shown?.intervalMinutes, original?.intervalMs, PlanValidation.InvalidInterval)
        check(at > nowMs || mayStayOverdue(at, interval), PlanValidation.TimeNotFuture)
        return Timing(at, interval)
    }

    /** An edit that leaves the time alone need not give a new one. It cannot turn an overdue plan on. */
    private fun mayStayOverdue(at: Long, interval: Long?): Boolean = original != null && original.nextAtMs == at && original.calendarTime == null &&
        (interval == null) == (original.intervalMs == null) && (!draft.enabled || original.enabled)

    private fun byCalendar(zone: ZoneId, window: Window, keepStart: Boolean): Timing {
        val days = if (draft.repeat == PlanRepeat.Daily) emptyList() else draft.weekdays.sorted()
        check(draft.repeat == PlanRepeat.Daily || days.isNotEmpty() && days.all { it in 1..7 }, PlanValidation.InvalidWeekdays)
        val clocks = planClockEntries(draft.clock)?.map(::formatPlanClock) ?: fail(PlanValidation.InvalidClock)
        val kept = original?.takeIf { it.calendarTime != null && it.clocks == clocks && it.calendarZone == zone.id && it.calendarDays.toSet() == days.toSet() }
            ?.nextAtMs?.takeIf { keepStart && (it > nowMs || waits(window)) }
        return Timing(kept ?: nextCalendarAt(clocks, zone.id, days, nowMs), clocks = clocks, days = days)
    }

    /** The due run waits for its window or an idle phone, before and after this edit. */
    private fun waits(window: Window): Boolean = original != null && original.enabled && draft.enabled &&
        original.executionWindowZone == window.zone && original.executionWindows == window.windows &&
        (window.windows.isNotEmpty() || original.idleOnly && draft.whenIdle)

    /** Whole minutes. A value that is no whole number of minutes stays exact as long as nobody changes what is shown. */
    private fun minutes(text: String, shown: String?, exactMs: Long?, reason: PlanValidation): Long {
        if (exactMs != null && text.trim() == shown) return exactMs
        val minutes = text.trim().toLongOrNull()?.takeIf { it in 1..MINUTES_MAX } ?: fail(reason)
        return minutes * MINUTE_MS
    }

    private fun zone(text: String, reason: PlanValidation): ZoneId = runCatching { ZoneId.of(text.trim()) }.getOrNull() ?: fail(reason)
    private fun check(ok: Boolean, reason: PlanValidation) { if (!ok) fail(reason) }
    private fun fail(reason: PlanValidation): Nothing = throw PlanValidationException(reason)
}
