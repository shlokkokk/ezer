package com.shlok.ezer.core.general

import com.shlok.ezer.core.tool.argStr
import kotlinx.serialization.json.JsonObject
import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.bool
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.okObj
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.tool.strArray
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.DEEPSEEK_OFF_PEAK_WINDOWS
import com.shlok.ezer.core.trigger.DEEPSEEK_OFF_PEAK_ZONE
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.trigger.PlanValidation
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.clockProblem
import com.shlok.ezer.core.trigger.customExecutionWindow
import com.shlok.ezer.core.trigger.editedTrigger
import com.shlok.ezer.core.trigger.nextCalendarAt
import com.shlok.ezer.core.trigger.normalizedCalendarTimes
import com.shlok.ezer.core.trigger.toPlanDraft
import com.shlok.ezer.core.trigger.upcoming
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object ScheduleTask : AgentTool {
    override val verb = Verb.ScheduleTask
    override val risk = Risk.External
    override val approvalRisk = ApprovalRisk(ActionRisk.External)

    /** A plan asks for itself when it runs. Only deleting one takes something away. */
    override fun approvalRisk(args: JsonObject) = ApprovalRisk(ActionRisk.External, quiet = args.argStr("op") != "delete")
    override val offScreen = true
    override val logged = true
    override val def = ToolDef("schedule_task", Prompts.tool("schedule_task"), mapOf(
        "op" to str("create (default), list, edit, pause, resume, delete, run_now, or reschedule.",
            listOf("create", "list", "edit", "pause", "resume", "delete", "run_now", "reschedule")),
        "triggerId" to str("Plan ID returned by list or create; required for edit/pause/resume/delete/run_now/reschedule."),
        "goal" to str("What to do when the time arrives."),
        "to" to strArray("Everybody this task will write to or call: each name or number exactly as the user said it. Required whenever the task sends a message or calls. The phone looks them up now and asks the user when several fit, so that nothing is unclear when the task runs. For edit, [] removes them.", 20),
        "at" to str("Optional first time as ISO 8601 with timezone. Required on create unless repeatAt or repeatTimes is given."),
        "intervalMinutes" to int("Repeat interval in minutes. For edit only, 0 clears the interval and makes it a one-time plan.", 0, 525600),
        "repeatAt" to str("Daily local clock HH:mm, e.g. 09:00. Alternative to repeatTimes. For edit only, an empty string clears calendar repetition."),
        "repeatTimes" to strArray("Daily local clocks HH:mm, e.g. [\"08:00\",\"20:00\"]. Alternative to repeatAt; duplicates are merged. For edit, [] clears calendar repetition.", 1440),
        "repeatZone" to str("IANA time zone for repeatAt/repeatTimes, e.g. Asia/Shanghai; defaults to this device's zone."),
        "weekdays" to strArray("Optional days for repeatAt/repeatTimes: MON,TUE,WED,THU,FRI,SAT,SUN. Omit for every day.", 7),
        "condition" to str("Read only condition checked before the goal. For edit, an empty string removes it."),
        "notifyWhen" to str("With condition: becomes_met (default) runs the goal only when the condition changes from not met to met; each_time_met runs it on every check that finds it met.",
            listOf("becomes_met", "each_time_met")),
        "cooldownMinutes" to int("With condition: minimum minutes between goal runs. For edit, 0 clears the cooldown.", 0, 525600),
        "reminder" to str("Fixed reminder text, delivered without a model. For edit, an empty string switches back to a normal task."),
        "whenIdle" to bool("If true, run only while no foreground task is active; the watchdog retries while busy."),
        "executionWindow" to str("When model work may run: anytime (default), deepseek_off_peak, or custom. Due runs wait for the next opening; run_now and fixed reminders bypass it.", listOf("anytime", "deepseek_off_peak", "custom")),
        "executionStart" to str("With custom: local window start HH:mm. Windows may cross midnight."),
        "executionEnd" to str("With custom: local window end HH:mm, or 24:00. Must differ from executionStart."),
        "executionZone" to str("With custom: IANA time zone; defaults to the device's zone. DeepSeek off-peak always uses UTC and avoids weekday 01:00-04:00 and 06:00-10:00 peak hours; weekends are all day."),
        "enabled" to bool("create only: false saves the new plan paused. edit and reschedule never turn a plan on or off; use op=pause/resume for that."),
    ), emptyList())

    override fun available(ctx: ToolContext) = ctx.config.scheduleTrigger != null || ctx.config.scheduleAdmin != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val thread = ctx.config.conversationId ?: return ToolExecution(okObj { put("scheduled", false); put("reason", "no_thread") })
        val op = a.str("op") ?: "create"
        if (op != "create") {
            val admin = ctx.config.scheduleAdmin ?: return ToolExecution(okObj { put("ok", false); put("reason", "unavailable") })
            if (op == "list") return ToolExecution(okObj {
                val plans = admin.list(thread)
                put("plans", buildJsonArray { plans.forEach { plan ->
                    add(buildJsonObject {
                        put("id", plan.id); put("threadId", plan.threadId); put("goal", plan.goal); put("enabled", plan.enabled)
                        put("nextAtMs", plan.nextAtMs); put("nextAt", Instant.ofEpochMilli(plan.nextAtMs).toString())
                        plan.reminderText?.let { put("reminder", it) }
                        PlanPeople(plan.people, plan.openPeople, plan.sendsAllowed).list(this)
                        plan.intervalMs?.let { put("intervalMinutes", it / 60_000) }
                        if (plan.calendarTimes.isNotEmpty()) {
                            put("repeatTimes", buildJsonArray { plan.calendarClocks().forEach { add(JsonPrimitive(it)) } })
                        } else plan.calendarTime?.let { put("repeatAt", it) }
                        plan.calendarZone?.let { put("repeatZone", it) }
                        put("weekdays", buildJsonArray { plan.calendarDays.forEach { add(JsonPrimitive(java.time.DayOfWeek.of(it).name.take(3))) } })
                        put("whenIdle", plan.idleOnly)
                        val execution = plan.toPlanDraft()
                        put("executionWindow", windowWire(execution.executionWindow))
                        if (execution.executionWindow != PlanExecutionWindow.Anytime) {
                            put("executionZone", plan.executionWindowZone)
                            if (execution.executionWindow == PlanExecutionWindow.Custom) {
                                put("executionStart", execution.windowStart)
                                put("executionEnd", execution.windowEnd)
                            }
                        }
                        plan.conditionGoal?.let { put("condition", it); put("notifyWhen", plan.notifyWhen.wire) }
                        plan.cooldownMs?.let { put("cooldownMinutes", it / 60_000) }
                        plan.lastValue?.let { put("lastValue", Untrusted.wrap(it)) }
                        plan.baselineValue?.let { put("baselineValue", Untrusted.wrap(it)) }
                    })
                } })
                if (plans.any { !it.enabled }) put("note", OFF_PLANS_NOTE)
            })
            val id = a.str("triggerId") ?: return ToolExecution(okObj { put("changed", false); put("reason", "missing_trigger_id") })
            if (op == "edit") {
                val people = PlanPeople.settle(a.strList("to", 0, 20, itemMax = 80), ctx)
                val edited = try { admin.edit(thread, id) { current ->
                    // What the user allowed was for the old text and the old people.
                    editedPlan(a, current).let { p -> if (p.goal == current.goal && people == null) p else p.copy(sendsAllowed = people?.allowed == true) }
                        .let { p -> if (people == null) p else p.copy(people = people.people, openPeople = people.open) }
                } } catch (e: PlanValidationException) {
                    return ToolExecution(okObj { put("changed", false); put("reason", "invalid_plan"); put("detail", e.reason.name) })
                } ?: return ToolExecution(okObj { put("changed", false); put("reason", "plan_not_found") })
                val updated = edited.plan
                val saved = edited.scheduled
                return ToolExecution(committed = true, content = okObj {
                    put("changed", true); put("triggerId", id); put("enabled", updated.enabled)
                    people?.report(this)
                    put("goal", updated.goal)
                    updated.reminderText?.let { put("reminder", it) }
                    listOfNotNull(
                        stillOffNote(a.o["enabled"]?.takeIf { it !is JsonNull }?.let { a.bool("enabled", updated.enabled) }, updated.enabled),
                        if (updated.reminderText != null && a.o["goal"] != null && (a.o["reminder"] == null || a.o["reminder"] is JsonNull))
                            "This plan is a fixed reminder, so the text the user sees is its reminder, which was not changed. " +
                            "Pass reminder= to change what it delivers; goal alone does not change what the user sees."
                        else null,
                    ).joinToString(" ").ifEmpty { null }?.let { put("note", it) }
                    put("nextAt", Instant.ofEpochMilli(updated.nextAtMs).toString())
                    put("upcoming", buildJsonArray { upcoming(updated, System.currentTimeMillis(), 3).forEach { add(JsonPrimitive(Instant.ofEpochMilli(it).toString())) } })
                    if (!saved.onTime) { put("exactAlarm", false); put("userNotified", saved.userNotified)
                        put("message", "Saved, but the phone has not granted alarms & reminders permission; this plan may run late or not start. Tell the user plainly.") }
                })
            }
            val changed = when (op) {
                "pause" -> admin.setEnabled(thread, id, false)
                "resume" -> admin.setEnabled(thread, id, true)
                "delete" -> admin.remove(thread, id)
                "run_now" -> admin.runNow(thread, id)
                "reschedule" -> {
                    val at = runCatching { Instant.parse(a.str("at") ?: error("missing time")).toEpochMilli() }.getOrNull()
                        ?: return ToolExecution(okObj { put("changed", false); put("reason", "invalid_time") })
                    if (at <= System.currentTimeMillis()) return ToolExecution(okObj { put("changed", false); put("reason", "time_not_future") })
                    admin.reschedule(thread, id, at)
                }
                else -> return ToolExecution(okObj { put("changed", false); put("reason", "invalid_op") })
            }
            return ToolExecution(committed = changed && op != "run_now", content = okObj {
                put("changed", changed)
                if (changed && op == "reschedule") admin.list(thread).firstOrNull { it.id == id }?.let { plan ->
                    put("enabled", plan.enabled)
                    stillOffNote(null, plan.enabled)?.let { put("note", it) }
                }
                if (!changed) put("reason", admin.list(thread).firstOrNull { it.id == id }.let { plan ->
                    if (op != "resume" || plan == null) "plan_not_found" else if (plan.clockProblem() != null) "invalid_plan" else "already_ran"
                })
            })
        }
        val goal = a.str("goal", max = 4000) ?: return ToolExecution(okObj { put("scheduled", false); put("reason", "missing_goal") })
        val first = a.str("at")
        val repeatAt = a.str("repeatAt")
        val repeatTimes = a.strList("repeatTimes", 1, 1440, itemMax = 8)
        if (repeatAt != null && repeatTimes != null) return ToolExecution(okObj { put("scheduled", false); put("reason", "repeat_clock_conflict") })
        val clocks = runCatching { (repeatTimes ?: repeatAt?.let(::listOf))?.let(::normalizedCalendarTimes) }
            .getOrElse { return ToolExecution(okObj { put("scheduled", false); put("reason", "invalid_time") }) }
        val interval = a.int("intervalMinutes", 1, 525600)?.toLong()?.times(60_000)
        if (clocks != null && interval != null) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "repeat_and_interval_conflict")
        })
        val zone = a.str("repeatZone") ?: ZoneId.systemDefault().id
        val days = a.strList("weekdays", 1, 7)?.map { day ->
            listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").indexOf(day.uppercase()) + 1
        }.orEmpty()
        if (days.any { it == 0 } || (clocks == null && days.isNotEmpty())) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "invalid_weekdays")
        })
        val at = runCatching {
            val firstMs = first?.let { Instant.parse(it).toEpochMilli() }
            if (clocks == null) firstMs ?: error("missing time")
            else {
                ZoneId.of(zone)
                nextCalendarAt(clocks, zone, days, maxOf(System.currentTimeMillis(), (firstMs ?: 0) - 1))
            }
        }.getOrElse { return ToolExecution(okObj { put("scheduled", false); put("reason", "invalid_time") }) }
        if (clocks == null && interval == null && at <= System.currentTimeMillis()) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "time_not_future")
        })
        val condition = a.str("condition", max = 2000)
        val reminder = a.str("reminder", max = 2000)
        if (reminder != null && condition != null) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "reminder_and_condition_conflict")
        })
        val execution = try { executionSpec(a) } catch (e: PlanValidationException) {
            return ToolExecution(okObj { put("scheduled", false); put("reason", "invalid_execution_window") })
        }
        if (reminder != null && execution.mode != PlanExecutionWindow.Anytime) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "reminder_execution_window_conflict")
        })
        val notifyRaw = a.str("notifyWhen")
        val cooldown = a.int("cooldownMinutes", 1, 525600)?.toLong()?.times(60_000)
        if ((notifyRaw != null || cooldown != null) && condition == null) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "condition_option_without_condition")
        })
        val notifyWhen = if (notifyRaw == null) ConditionNotify.BecomesMet else ConditionNotify.ofWire(notifyRaw)
            ?: return ToolExecution(okObj { put("scheduled", false); put("reason", "invalid_notify_when") })
        val trigger = TriggerDefinition(UUID.randomUUID().toString(), thread, goal, at, interval, condition,
            idleOnly = a.bool("whenIdle", false), reminderText = reminder,
            calendarTime = clocks?.first(), calendarZone = if (clocks != null) zone else null, calendarDays = days,
            notifyWhen = notifyWhen, cooldownMs = cooldown, enabled = a.bool("enabled", true),
            calendarTimes = clocks?.takeIf { it.size > 1 }.orEmpty(),
            executionWindowZone = execution.zone, executionWindows = execution.windows)
        val create = ctx.config.scheduleTrigger ?: return ToolExecution(okObj {
            put("scheduled", false); put("reason", "unavailable")
        })
        val people = if (reminder == null) PlanPeople.settle(a.strList("to", 0, 20, itemMax = 80), ctx) else null
        val saved = create(people?.let { trigger.copy(people = it.people, openPeople = it.open, sendsAllowed = it.allowed) } ?: trigger)
        return ToolExecution(committed = true, content = okObj {
            put("scheduled", true); put("triggerId", trigger.id); put("atMs", at)
            people?.report(this)
            if (!saved.onTime) {
                put("exactAlarm", false)
                put("userNotified", saved.userNotified)
                put("message", "Saved, but the phone has not granted Ezer the alarms & reminders permission, so this task may run late or not start at all. " +
                    (if (saved.userNotified) "Ezer has just shown the user a notification that opens the setting. "
                    else "The user has not been shown a prompt for it this time. ") +
                    "Tell the user plainly that scheduled tasks need this permission and that it can be turned on from Ezer's scheduled tasks page.")
            }
        })
    }

    
    private fun stillOffNote(requested: Boolean?, enabled: Boolean): String? = buildList {
        if (requested != null && requested != enabled) add("edit does not turn plans on or off, so enabled was not changed; " +
            "use op=${if (requested) "resume" else "pause"} only if the user asked for exactly that.")
        if (!enabled) add("This plan is still paused: changing it did not turn it on. The user may have paused it on the plans page, " +
            "so earlier messages here can still describe it as on. Tell the user it stays paused and will not run until turned on, " +
            "and ask whether to turn it on; do not call resume unless the user says to.")
    }.joinToString(" ").ifEmpty { null }

    private const val OFF_PLANS_NOTE = "Plans with enabled=false are off: paused by the user, or one-time plans that already ran. " +
        "Leave them off when changing them; resume one only if the user asks to turn it on."

    private data class ExecutionSpec(
        val mode: PlanExecutionWindow,
        val zone: String?,
        val windows: List<ExecutionWindow>,
        val start: String,
        val end: String,
    )

    private fun invalidWindow(): Nothing = throw PlanValidationException(PlanValidation.InvalidExecutionWindow)

    
    private fun executionSpec(a: Args, original: TriggerDefinition? = null): ExecutionSpec {
        val previous = original?.toPlanDraft()
        val raw = a.str("executionWindow")
        if (original == null && raw == null && listOf("executionStart", "executionEnd", "executionZone").any { a.o[it] != null }) invalidWindow()
        val mode = when (raw) {
            null -> previous?.executionWindow ?: PlanExecutionWindow.Anytime
            "anytime" -> PlanExecutionWindow.Anytime
            "deepseek_off_peak" -> PlanExecutionWindow.DeepSeekOffPeak
            "custom" -> PlanExecutionWindow.Custom
            else -> invalidWindow()
        }
        val start = a.str("executionStart") ?: previous?.windowStart ?: "22:00"
        val end = a.str("executionEnd") ?: previous?.windowEnd ?: "02:00"
        return when (mode) {
            PlanExecutionWindow.Anytime -> ExecutionSpec(mode, null, emptyList(), start, end)
            PlanExecutionWindow.DeepSeekOffPeak -> ExecutionSpec(mode, DEEPSEEK_OFF_PEAK_ZONE, DEEPSEEK_OFF_PEAK_WINDOWS, start, end)
            PlanExecutionWindow.Custom -> {
                val zone = a.str("executionZone") ?: original?.executionWindowZone?.takeIf {
                    previous?.executionWindow == PlanExecutionWindow.Custom
                } ?: ZoneId.systemDefault().id
                val window = try {
                    ZoneId.of(zone)
                    customExecutionWindow(start, end)
                } catch (e: Exception) {
                    invalidWindow()
                }
                ExecutionSpec(mode, zone, listOf(window), start, end)
            }
        }
    }

    private fun windowWire(mode: PlanExecutionWindow): String = when (mode) {
        PlanExecutionWindow.Anytime -> "anytime"
        PlanExecutionWindow.DeepSeekOffPeak -> "deepseek_off_peak"
        PlanExecutionWindow.Custom -> "custom"
    }

    
    private fun editedPlan(a: Args, original: TriggerDefinition): TriggerDefinition {
        val goal = a.str("goal", max = 4000) ?: original.goal
        val reminder = a.str("reminder", min = 0, max = 2000)?.trim()?.ifEmpty { null }
            .let { if (a.o["reminder"] == null || a.o["reminder"] is JsonNull) original.reminderText else it }
        val condition = a.str("condition", min = 0, max = 2000)?.trim() ?: original.conditionGoal.orEmpty()
        val execution = executionSpec(a, original)
        if (reminder != null && a.str("executionWindow") != null && execution.mode != PlanExecutionWindow.Anytime) invalidWindow()
        val clock = a.str("repeatAt", min = 0)
        val times = a.strList("repeatTimes", 0, 1440, itemMax = 8)
        if (clock != null && times != null) throw ArgError("repeatTimes", "use repeatAt or repeatTimes, not both")
        var clocks = times ?: clock?.let { if (it.isBlank()) emptyList() else listOf(it) } ?: original.calendarClocks()
        val minutes = a.int("intervalMinutes", 0, 525600)
        var interval = minutes?.toLong()?.times(60_000)?.takeIf { it > 0 } ?: original.intervalMs.takeIf { minutes == null }
        if ((times != null || clock != null) && clocks.isNotEmpty()) {
            if (minutes != null && minutes > 0) throw ArgError("intervalMinutes", "cannot combine interval and calendar clocks")
            interval = null
        } else if (minutes != null && minutes > 0) clocks = emptyList()
        val weekdays = a.strList("weekdays", 0, 7)?.map { day ->
            listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").indexOf(day.uppercase()) + 1
        } ?: original.calendarDays
        if (weekdays.any { it == 0 } || (clocks.isEmpty() && a.o["weekdays"] != null && weekdays.isNotEmpty()))
            throw ArgError("weekdays", "requires calendar clocks and valid weekdays")
        val notify = a.str("notifyWhen")?.let { ConditionNotify.ofWire(it) ?: throw ArgError("notifyWhen", "unknown mode") }
            ?: original.notifyWhen
        val cooldown = a.int("cooldownMinutes", 0, 525600)
        if (condition.isBlank() && (a.str("notifyWhen") != null || (cooldown ?: 0) > 0))
            throw ArgError("condition", "notifyWhen and cooldown require a condition")
        val at = a.str("at") ?: Instant.ofEpochMilli(original.nextAtMs).toString()
        val now = System.currentTimeMillis()
        val draft = original.toPlanDraft().copy(
            content = reminder ?: goal, reminder = reminder != null, condition = condition,
            firstAt = at, intervalMinutes = ((interval ?: 0) / 60_000).toString(),
            clock = clocks.joinToString(", "), zone = a.str("repeatZone") ?: original.calendarZone ?: ZoneId.systemDefault().id,
            weekdays = weekdays.toSet(),
            repeat = when { clocks.isNotEmpty() -> if (weekdays.isEmpty()) PlanRepeat.Daily else PlanRepeat.Weekly
                interval != null -> PlanRepeat.Interval; else -> PlanRepeat.Once },
            whenIdle = a.bool("whenIdle", original.idleOnly), enabled = original.enabled, notifyWhen = notify,
            cooldownMinutes = cooldown?.takeIf { it > 0 }?.toString() ?: if (cooldown == null) original.cooldownMs?.let { (it / 60_000).toString() }.orEmpty() else "",
            executionWindow = execution.mode, windowStart = execution.start, windowEnd = execution.end,
            executionZone = execution.zone ?: original.toPlanDraft().executionZone,
        )
        val floor = if (clocks.isNotEmpty() && a.str("at") != null) {
            val first = runCatching { Instant.parse(at).toEpochMilli() }.getOrElse { throw ArgError("at", "must be ISO 8601 with timezone") }
            maxOf(now, first - 1)
        } else now
        val keepsCallAuthorization = goal == original.goal && reminder == null && draft.condition.trim().ifEmpty { null } == original.conditionGoal
        val updated = editedTrigger(draft, original, original.id, original.threadId, floor, preserveFutureCalendarStart = false)
            .copy(
                goal = goal, reminderText = reminder,
                preauthorizedCallNumber = original.preauthorizedCallNumber.takeIf { keepsCallAuthorization },
            )
        val timingChanged = listOf("at", "intervalMinutes", "repeatAt", "repeatTimes", "repeatZone", "weekdays")
            .any { a.o[it] != null && a.o[it] !is JsonNull }
        return if (timingChanged) updated else updated.copy(nextAtMs = original.nextAtMs)
    }
}
