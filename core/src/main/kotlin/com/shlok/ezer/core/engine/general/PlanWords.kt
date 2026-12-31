package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.ArgProblem
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.trigger.clocks
import com.shlok.ezer.core.engine.trigger.customExecutionWindow
import com.shlok.ezer.core.engine.trigger.editedTrigger
import com.shlok.ezer.core.engine.trigger.formatPlanEditorTime
import com.shlok.ezer.core.engine.trigger.nextCalendarAt
import com.shlok.ezer.core.engine.trigger.normalizedCalendarTimes
import com.shlok.ezer.core.engine.trigger.toPlanDraft
import com.shlok.ezer.core.general.PlanPeople
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.engine.trigger.DEEPSEEK_OFF_PEAK_WINDOWS
import com.shlok.ezer.core.engine.trigger.DEEPSEEK_OFF_PEAK_ZONE
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.trigger.PlanValidation
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSource
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID

/** Why a plan cannot be made as asked. */
internal class PlanRefused(val reason: String) : Exception(reason)

private const val MINUTE_MS = 60_000L
private const val GOAL_LENGTH = 4_000
private const val TEXT_LENGTH = 2_000
private const val LONGEST = 525_600
private val DAYS = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
private val NOTIFY = mapOf("becomes_met" to ConditionNotify.BecomesMet, "each_time_met" to ConditionNotify.EachTimeMet)
private val WINDOWS = mapOf("anytime" to PlanExecutionWindow.Anytime, "deepseek_off_peak" to PlanExecutionWindow.DeepSeekOffPeak, "custom" to PlanExecutionWindow.Custom)

internal fun ConditionNotify.word(): String = NOTIFY.entries.first { it.value == this }.key
internal fun PlanExecutionWindow.word(): String = WINDOWS.entries.first { it.value == this }.key
internal fun dayWord(day: Int): String = DAYS[day - 1]

/** What a call says about a plan. A field that is not given is null, an empty one takes the thing away. */
internal class PlanWords(private val args: ToolArgs) {
    val goal: String? = args.text("goal", max = GOAL_LENGTH)?.trim()
    val reminder: String? = given("reminder", TEXT_LENGTH)
    val condition: String? = given("condition", TEXT_LENGTH)
    val people: List<String>? = args.texts("to", 0..MOST_PEOPLE, NAME)

    fun at(): ZonedDateTime? = args.text("at")?.let { text ->
        runCatching { OffsetDateTime.parse(text.trim()).toZonedDateTime() }.getOrNull() ?: runCatching { ZonedDateTime.parse(text.trim()) }.getOrNull() ?: throw ArgProblem("at", "must be ISO 8601 with timezone")
    }

    /** The start of a plan that is still to be made or moved. */
    fun start(): Long? = try { at()?.toInstant()?.toEpochMilli() } catch (_: ArgProblem) { throw PlanRefused("invalid_time") }

    private fun moment(): ZonedDateTime? = try { at() } catch (_: ArgProblem) { throw PlanValidationException(PlanValidation.InvalidFirstTime) }

    /** Here an empty text says something too. */
    private fun given(name: String, max: Int): String? = when (val value = args.given(name)) {
        null -> null
        is JsonPrimitive -> value.content.trim().takeIf { value.isString && it.length <= max } ?: throw ArgProblem(name, "must be a string of at most $max characters")
        else -> throw ArgProblem(name, "must be a string")
    }

    private val oneClock get() = given("repeatAt", max = 5)
    private val manyClocks get() = args.texts("repeatTimes", 0..MOST_CLOCKS, 5)
    private fun clocks(): List<String>? = oneClock?.let { if (it.isEmpty()) emptyList() else listOf(it) } ?: manyClocks
    private fun days(): List<Int>? = args.texts("weekdays", 0..DAYS.size, 3)?.map { DAYS.indexOf(it.uppercase(Locale.ROOT)) + 1 }?.distinct()?.sorted()

    fun made(threadId: String, now: Long): TriggerDefinition {
        val goal = goal ?: throw PlanRefused("missing_goal")
        val at = start()
        val every = args.whole("intervalMinutes", 1, LONGEST)
        if (oneClock != null && manyClocks != null) throw PlanRefused("repeat_clock_conflict")
        val clocks = clocks().orEmpty()
        if (clocks.isNotEmpty() && every != null) throw PlanRefused("repeat_and_interval_conflict")
        val days = days().orEmpty()
        if (0 in days || days.isNotEmpty() && clocks.isEmpty()) throw PlanRefused("invalid_weekdays")
        val zone = args.text("repeatZone")?.trim() ?: here()
        val times = if (clocks.isEmpty()) emptyList() else runCatching { ZoneId.of(zone); normalizedCalendarTimes(clocks) }.getOrNull() ?: throw PlanRefused("invalid_time")
        val next = when {
            times.isNotEmpty() -> nextCalendarAt(times, zone, days, maxOf(now, (at ?: now) - 1))
            else -> at ?: throw PlanRefused("invalid_time")
        }
        if (every == null && next <= now) throw PlanRefused("time_not_future")
        val condition = condition?.ifEmpty { null }
        val reminder = reminder?.ifEmpty { null }
        if (condition != null && reminder != null) throw PlanRefused("reminder_and_condition_conflict")
        val window = window() ?: Window(PlanExecutionWindow.Anytime)
        if (reminder != null && window.mode != PlanExecutionWindow.Anytime) throw PlanRefused("reminder_execution_window_conflict")
        val notify = args.text("notifyWhen")?.trim()
        val cooldown = args.whole("cooldownMinutes", 1, LONGEST)
        if (condition == null && (notify != null || cooldown != null)) throw PlanRefused("condition_option_without_condition")
        return TriggerDefinition(
            UUID.randomUUID().toString(), threadId, goal, next, intervalMs = every?.let { it * MINUTE_MS }, conditionGoal = condition, enabled = args.flag("enabled") ?: true,
            idleOnly = args.flag("whenIdle") ?: false, reminderText = reminder, calendarTime = times.firstOrNull(), calendarZone = zone.takeIf { times.isNotEmpty() },
            calendarDays = days, notifyWhen = if (notify == null) ConditionNotify.BecomesMet else NOTIFY[notify] ?: throw PlanRefused("invalid_notify_when"), cooldownMs = cooldown?.let { it * MINUTE_MS },
            calendarTimes = times.takeIf { it.size > 1 }.orEmpty(), source = TriggerSource.Model, executionWindowZone = window.zone, executionWindows = window.windows,
        )
    }

    /** [stored] with what the call names. The rest stays exactly as it is, and so does whether it is on. */
    fun changed(stored: TriggerDefinition, people: PlanPeople?, now: Long): TriggerDefinition {
        val was = stored.toPlanDraft()
        val reminds = reminder?.isNotEmpty() ?: (stored.reminderText != null)
        val content = if (reminds) reminder ?: stored.reminderText!! else goal ?: stored.goal
        var draft = timed(was, stored).copy(content = content, reminder = reminds, people = people?.people ?: was.people, openPeople = people?.open ?: was.openPeople)
        condition?.let { draft = draft.copy(condition = it) }
        args.flag("whenIdle")?.let { draft = draft.copy(whenIdle = it) }
        val notify = args.text("notifyWhen")?.trim()
        val cooldown = args.whole("cooldownMinutes", 0, LONGEST)
        val mode = notify?.let { NOTIFY[it] ?: throw ArgProblem("notifyWhen", "unknown mode") }
        if (draft.condition.isEmpty() && (notify != null || (cooldown ?: 0) > 0)) throw ArgProblem("condition", "notifyWhen and cooldown require a condition")
        mode?.let { draft = draft.copy(notifyWhen = it) }
        cooldown?.let { draft = draft.copy(cooldownMinutes = if (it == 0) "" else "$it") }
        val window = args.text("executionWindow")?.let { WINDOWS[it.trim()] ?: throw PlanValidationException(PlanValidation.InvalidExecutionWindow) } ?: was.executionWindow.takeUnless { !reminder.isNullOrEmpty() } ?: PlanExecutionWindow.Anytime
        if (reminds && window != PlanExecutionWindow.Anytime) throw PlanValidationException(PlanValidation.InvalidExecutionWindow)
        draft = draft.copy(executionWindow = window,
            executionZone = args.text("executionZone")?.trim() ?: was.executionZone.takeIf { was.executionWindow == PlanExecutionWindow.Custom } ?: here(),
            windowStart = args.text("executionStart") ?: draft.windowStart, windowEnd = args.text("executionEnd") ?: draft.windowEnd)
        // Another text or other people are not what the user said yes to.
        val otherText = goal != null && goal != stored.goal || reminds != (stored.reminderText != null)
        val otherCheck = condition != null && condition != stored.conditionGoal.orEmpty()
        draft = draft.copy(sendsAllowed = people?.allowed ?: (stored.sendsAllowed && !otherText), preauthorizedCallNumber = if (otherText || otherCheck) "" else draft.preauthorizedCallNumber)
        if (window == PlanExecutionWindow.Custom && runCatching { customExecutionWindow(draft.windowStart, draft.windowEnd) }.isFailure)
            throw PlanValidationException(PlanValidation.InvalidExecutionWindow)
        val at = if (draft.repeat == PlanRepeat.Daily || draft.repeat == PlanRepeat.Weekly) at()?.toInstant()?.toEpochMilli() else null
        val edited = editedTrigger(draft, stored, stored.id, stored.threadId, now, preserveFutureCalendarStart = TIMING.none { args.given(it) != null })
        val start = if (at != null) nextCalendarAt(edited.clocks, edited.calendarZone!!, edited.calendarDays, maxOf(now, at - 1)) else edited.nextAtMs
        return edited.copy(goal = goal ?: stored.goal, people = people?.people ?: edited.people, openPeople = people?.open ?: edited.openPeople, nextAtMs = start)
    }

    private fun timed(was: PlanDraft, stored: TriggerDefinition): PlanDraft {
        val every = args.whole("intervalMinutes", 0, LONGEST)
        if (oneClock != null && manyClocks != null) throw ArgProblem("repeatTimes", "use repeatAt or repeatTimes, not both")
        val clocks = clocks()
        if (!clocks.isNullOrEmpty() && (every ?: 0) > 0) throw ArgProblem("intervalMinutes", "cannot combine interval and calendar clocks")
        var draft = was.copy(zone = args.text("repeatZone")?.trim() ?: stored.calendarZone ?: here())
        val calendar = clocks?.isNotEmpty() ?: (stored.calendarTime != null && (every ?: 0) == 0)
        val days = days()
        if (!days.isNullOrEmpty() && (0 in days || !calendar)) throw ArgProblem("weekdays", "requires calendar clocks and valid weekdays")
        if (calendar) {
            val on = days?.toSet() ?: draft.weekdays
            return draft.copy(repeat = if (on.isEmpty()) PlanRepeat.Daily else PlanRepeat.Weekly, weekdays = on, clock = clocks?.joinToString(", ") ?: draft.clock)
        }
        val minutes = every ?: 0
        draft = when {
            minutes > 0 -> draft.copy(repeat = PlanRepeat.Interval, intervalMinutes = "$minutes")
            every == 0 || stored.intervalMs == null -> draft.copy(repeat = PlanRepeat.Once)
            else -> draft.copy(repeat = PlanRepeat.Interval)
        }
        val at = moment() ?: if (draft.zone == was.zone && stored.calendarTime == null) return draft else Instant.ofEpochMilli(stored.nextAtMs).atZone(ZoneId.of("UTC"))
        val local = at.withZoneSameInstant(runCatching { ZoneId.of(draft.zone) }.getOrNull() ?: throw PlanValidationException(PlanValidation.InvalidZone))
        return draft.copy(firstAt = formatPlanEditorTime(local.toLocalDateTime()), copiedFirstAt = local)
    }

    private fun here() = ZoneId.systemDefault().id

    private class Window(val mode: PlanExecutionWindow, val zone: String? = null, val windows: List<ExecutionWindow> = emptyList())

    private fun window(): Window? {
        val refused = PlanRefused("invalid_execution_window")
        val asked = args.text("executionWindow")?.trim() ?: if (listOf("executionStart", "executionEnd", "executionZone").any { args.given(it) != null }) throw refused else return null
        return when (WINDOWS[asked] ?: throw refused) {
            PlanExecutionWindow.Anytime -> Window(PlanExecutionWindow.Anytime)
            PlanExecutionWindow.DeepSeekOffPeak -> Window(PlanExecutionWindow.DeepSeekOffPeak, DEEPSEEK_OFF_PEAK_ZONE, DEEPSEEK_OFF_PEAK_WINDOWS)
            PlanExecutionWindow.Custom -> {
                val zone = args.text("executionZone")?.trim() ?: here()
                val start = args.text("executionStart") ?: PlanDraft("", firstAt = "", zone = "").windowStart
                val end = args.text("executionEnd") ?: PlanDraft("", firstAt = "", zone = "").windowEnd
                val window = runCatching { ZoneId.of(zone); customExecutionWindow(start, end) }.getOrNull() ?: throw refused
                Window(PlanExecutionWindow.Custom, zone, listOf(window))
            }
        }
    }

    private companion object {
        const val MOST_PEOPLE = 20
        const val NAME = 200
        const val MOST_CLOCKS = 24
        val TIMING = listOf("intervalMinutes", "repeatAt", "repeatTimes", "repeatZone", "weekdays")
    }
}
