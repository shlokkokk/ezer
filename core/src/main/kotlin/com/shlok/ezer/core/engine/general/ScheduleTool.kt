package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as StepRisk
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.tool.textAt
import com.shlok.ezer.core.engine.trigger.hasReadableTime
import com.shlok.ezer.core.engine.trigger.toPlanDraft
import com.shlok.ezer.core.engine.trigger.upcoming
import com.shlok.ezer.core.general.PlanPeople
import com.shlok.ezer.core.person.PersonGuard
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.ScheduleAdmin
import com.shlok.ezer.core.trigger.Scheduled
import com.shlok.ezer.core.trigger.TriggerDefinition
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant

/** The plans of one conversation: making a new one, and looking after those that are there. */
internal class PlanDesk(
    val threadId: String?, val make: ((TriggerDefinition) -> Scheduled)?, val admin: ScheduleAdmin?, val people: () -> PersonGuard?, val asksFirst: () -> Boolean, val now: () -> Long = System::currentTimeMillis,
)

internal class ScheduleTool(private val desk: PlanDesk) : GeneralTool("schedule_task", Verb.ScheduleTask, Risk.External, Leaves.Phone, null, offScreen = true) {
    override val sheet = sheet(*FIELDS)

    override val logged get() = true

    /** Only taking a plan away needs a question of its own. */
    override fun judged(args: JsonObject) = StepRisk(ActionRisk.External, quiet = args.textAt("op")?.trim() != "delete")

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val op = args.text("op")?.trim() ?: CREATE
        val thread = desk.threadId ?: return refused("scheduled", "no_thread")
        if (op == CREATE) return create(PlanWords(args), thread)
        val admin = desk.admin ?: return refused("changed", "unavailable")
        if (op == "list") return list(admin.list(thread))
        val id = args.text("triggerId")?.trim() ?: return refused("changed", "missing_trigger_id")
        val plan = admin.list(thread).firstOrNull { it.id == id }
        return when (op) {
            "edit" -> if (plan == null) refused("changed", "plan_not_found") else edit(args, admin, thread, plan)
            "reschedule" -> {
                val at = try { PlanWords(args).start() } catch (e: PlanRefused) { return refused("changed", e.reason) } ?: return refused("changed", "invalid_time")
                if (at <= desk.now()) return refused("changed", "time_not_future")
                done(op, admin.reschedule(thread, id, at), plan) { admin.list(thread).firstOrNull { it.id == id } }
            }
            "pause" -> done(op, admin.setEnabled(thread, id, false), plan)
            "resume" -> if (plan != null && plan.isOver(desk.now())) refused("changed", "time_passed") else done(op, admin.setEnabled(thread, id, true), plan)
            "delete" -> done(op, admin.remove(thread, id), plan)
            "run_now" -> done(op, admin.runNow(thread, id), plan)
            else -> refused("changed", "invalid_op")
        }
    }

    private suspend fun create(words: PlanWords, thread: String): ToolExecution {
        val make = desk.make ?: return refused("scheduled", "unavailable")
        val plan = try { words.made(thread, desk.now()) } catch (e: PlanRefused) { return refused("scheduled", e.reason) }
        val people = if (plan.reminderText == null) settle(words) else null
        val saved = if (people == null) plan else plan.copy(people = people.people, openPeople = people.open, sendsAllowed = people.allowed)
        val result = make(saved)
        return answer {
            put("scheduled", true); put("triggerId", saved.id); put("atMs", saved.nextAtMs)
            people?.report(this)
            alarm(result, "Saved, but the phone has not granted Ezer the alarms & reminders permission, so this task may run late or not start at all. " +
                (if (result.userNotified) "Ezer has just shown the user a notification that opens the setting. " else "The user has not been shown a prompt for it this time. ") +
                "Tell the user plainly that scheduled tasks need this permission and that it can be turned on from Ezer's scheduled tasks page.")
        }.committing()
    }

    private suspend fun edit(args: ToolArgs, admin: ScheduleAdmin, thread: String, plan: TriggerDefinition): ToolExecution {
        val words = PlanWords(args)
        return try {
            // First whether it can be done at all. Nobody is asked about people for nothing.
            words.changed(plan, null, desk.now())
            val people = settle(words)
            val result = admin.edit(thread, plan.id) { words.changed(it, people, desk.now()) } ?: return refused("changed", "plan_not_found")
            answer {
                put("changed", true); put("triggerId", plan.id); put("enabled", result.plan.enabled); put("goal", result.plan.goal)
                result.plan.reminderText?.let { put("reminder", it) }
                put("nextAt", "${Instant.ofEpochMilli(result.plan.nextAtMs)}")
                next(result.plan)
                people?.report(this)
                val asked = args.flag("enabled")
                val notes = listOfNotNull(
                    asked?.takeIf { it != result.plan.enabled }?.let { "edit does not turn plans on or off, so enabled was not changed; use op=${if (it) "resume" else "pause"} only if the user asked for exactly that." },
                    STILL_OFF.takeIf { !result.plan.enabled },
                    REMINDER_TEXT.takeIf { result.plan.reminderText != null && words.goal != null && words.reminder == null },
                )
                if (notes.isNotEmpty()) put("note", notes.joinToString(" "))
                alarm(result.scheduled, "Saved, but the phone has not granted alarms & reminders permission; this plan may run late or not start. Tell the user plainly.")
            }.committing()
        } catch (e: PlanValidationException) { refused("changed", "invalid_plan", e.reason.name) }
        catch (e: PlanRefused) { refused("changed", e.reason) }
    }

    private suspend fun settle(words: PlanWords) = PlanPeople.settle(words.people, desk.people(), desk.asksFirst())

    private fun done(op: String, worked: Boolean, plan: TriggerDefinition?, after: () -> TriggerDefinition? = { null }): ToolExecution {
        if (!worked) return refused("changed", when {
            plan == null -> "plan_not_found"
            op == "resume" && !plan.hasReadableTime() -> "invalid_plan"
            op == "resume" -> "already_ran"
            else -> "plan_not_found"
        })
        return answer {
            put("changed", true)
            after()?.let { put("enabled", it.enabled); if (!it.enabled) put("note", STILL_OFF) }
        }.let { if (op == "run_now") it else it.committing() }
    }

    /** A plan for one moment that is off, and whose moment is gone. Turned on again it would start at once. */
    private fun TriggerDefinition.isOver(now: Long) = !enabled && intervalMs == null && calendarTime == null && nextAtMs <= now

    private fun list(plans: List<TriggerDefinition>) = answer {
        putJsonArray("plans") { plans.forEach { addJsonObject { describe(it) } } }
        if (plans.any { !it.enabled }) put("note", OFF)
    }

    private fun JsonObjectBuilder.describe(plan: TriggerDefinition) {
        put("id", plan.id); put("threadId", plan.threadId); put("goal", plan.goal); put("nextAtMs", plan.nextAtMs); put("nextAt", "${Instant.ofEpochMilli(plan.nextAtMs)}"); put("enabled", plan.enabled)
        plan.intervalMs?.let { put("intervalMinutes", it / MINUTE_MS) }
        val draft = plan.toPlanDraft()
        if (plan.calendarTime != null) {
            if (plan.calendarTimes.isEmpty()) put("repeatAt", plan.calendarTime) else put("repeatTimes", JsonArray(plan.calendarTimes.map(::JsonPrimitive))); put("repeatZone", plan.calendarZone)
        }
        put("weekdays", JsonArray(plan.calendarDays.map { JsonPrimitive(dayWord(it)) }))
        plan.conditionGoal?.let { put("condition", it); put("notifyWhen", plan.notifyWhen.word()) }
        plan.cooldownMs?.let { put("cooldownMinutes", it / MINUTE_MS) }
        plan.lastValue?.let { put("lastValue", Untrusted.wrap(it)) }
        plan.baselineValue?.let { put("baselineValue", Untrusted.wrap(it)) }
        plan.reminderText?.let { put("reminder", it) }
        put("whenIdle", plan.idleOnly)
        put("executionWindow", draft.executionWindow.word())
        if (draft.executionWindow == PlanExecutionWindow.Custom) { put("executionStart", draft.windowStart); put("executionEnd", draft.windowEnd) }
        plan.executionWindowZone?.let { put("executionZone", it) }
        PlanPeople(plan.people, plan.openPeople).list(this)
    }

    private fun JsonObjectBuilder.next(plan: TriggerDefinition) = putJsonArray("upcoming") { upcoming(plan, desk.now(), 3).forEach { add(JsonPrimitive("${Instant.ofEpochMilli(it)}")) } }

    private fun JsonObjectBuilder.alarm(result: Scheduled, words: String) {
        if (result.onTime) return
        put("exactAlarm", false); put("userNotified", result.userNotified); put("message", words)
    }

    /** Nothing was arranged, and it must not look as if. */
    private fun refused(what: String, reason: String, detail: String? = null): ToolExecution =
        failed(reason, REASONS[reason] ?: "Nothing was arranged or changed.",
            more = listOfNotNull(what to JsonPrimitive(false), "reason" to JsonPrimitive(reason), detail?.let { "detail" to JsonPrimitive(it) }).toMap())

    private companion object {
        const val CREATE = "create"
        const val MINUTE_MS = 60_000L
        const val OFF = "Plans with enabled=false are off: paused by the user, or one-time plans that already ran. Leave them off when changing them; resume one only if the user asks to turn it on."
        const val STILL_OFF = "This plan is still paused: changing it did not turn it on. The user may have paused it on the plans page, so earlier messages here can still describe it as on. Tell the user it stays paused and will not run until turned on, and ask whether to turn it on; do not call resume unless the user says to."
        const val REMINDER_TEXT = "This plan is a fixed reminder, so the text the user sees is its reminder, which was not changed. Pass reminder= to change what it delivers; goal alone does not change what the user sees."
        val REASONS = mapOf(
            "no_thread" to "Plans belong to a conversation, and this task has none.",
            "unavailable" to "Plans cannot be reached from this task.",
            "missing_goal" to "Say in goal what the plan should do.",
            "missing_trigger_id" to "Say in triggerId which plan is meant. op=list shows them.",
            "plan_not_found" to "This conversation has no plan with that id. op=list shows the ones it has.",
            "invalid_op" to "There is no such op.",
            "invalid_time" to "Give at as ISO 8601 with a timezone, or a clock time with repeatAt.",
            "time_not_future" to "That time has already passed. Give a later one.",
            "time_passed" to "This plan was for one moment, and that moment has passed. It stays off. Ask the user for a new time, set it with op=reschedule, then resume it.",
            "already_ran" to "This plan has already run, so there is nothing left to turn on.",
            "repeat_clock_conflict" to "Use repeatAt or repeatTimes, not both.",
            "repeat_and_interval_conflict" to "A plan repeats at clock times or every few minutes, not both.",
            "invalid_weekdays" to "Weekdays are MON to SUN and need repeatAt or repeatTimes.",
            "reminder_and_condition_conflict" to "A fixed reminder checks nothing, so it cannot have a condition.",
            "reminder_execution_window_conflict" to "A fixed reminder comes at its time, so it cannot wait for an execution window.",
            "condition_option_without_condition" to "notifyWhen and cooldownMinutes only go with a condition.",
            "invalid_notify_when" to "notifyWhen is becomes_met or each_time_met.",
            "invalid_execution_window" to "Use anytime, deepseek_off_peak, or custom with executionStart, executionEnd and a valid executionZone.",
            "invalid_plan" to "The plan would not be valid like this, so nothing was changed. detail says what is wrong.",
        )
        val FIELDS = arrayOf<Pair<String, JsonObject>>(
            "op" to textField("create (default), list, edit, pause, resume, delete, run_now, or reschedule.", listOf("create", "list", "edit", "pause", "resume", "delete", "run_now", "reschedule")),
            "triggerId" to textField("Plan ID returned by list or create; required for edit/pause/resume/delete/run_now/reschedule."),
            "goal" to textField("What to do when the time arrives."),
            "to" to textsField("Everybody this task will write to or call: each name or number exactly as the user said it. Required whenever the task sends a message or calls. The phone looks them up now and asks the user when several fit, so that nothing is unclear when the task runs. For edit, [] removes them.", max = 20),
            "at" to textField("Optional first time as ISO 8601 with timezone. Required on create unless repeatAt or repeatTimes is given."),
            "intervalMinutes" to wholeField("Repeat interval in minutes. For edit only, 0 clears the interval and makes it a one-time plan.", min = 0, max = 525600),
            "repeatAt" to textField("Daily local clock HH:mm, e.g. 09:00. Alternative to repeatTimes. For edit only, an empty string clears calendar repetition."),
            "repeatTimes" to textsField("Daily local clocks HH:mm, e.g. [\"08:00\",\"20:00\"]. Alternative to repeatAt; duplicates are merged. For edit, [] clears calendar repetition.", max = 1440),
            "repeatZone" to textField("IANA time zone for repeatAt/repeatTimes, e.g. Asia/Shanghai; defaults to this device's zone."),
            "weekdays" to textsField("Optional days for repeatAt/repeatTimes: MON,TUE,WED,THU,FRI,SAT,SUN. Omit for every day.", max = 7),
            "condition" to textField("Read only condition checked before the goal. For edit, an empty string removes it."),
            "notifyWhen" to textField("With condition: becomes_met (default) runs the goal only when the condition changes from not met to met; each_time_met runs it on every check that finds it met.", listOf("becomes_met", "each_time_met")),
            "cooldownMinutes" to wholeField("With condition: minimum minutes between goal runs. For edit, 0 clears the cooldown.", min = 0, max = 525600),
            "reminder" to textField("Fixed reminder text, delivered without a model. For edit, an empty string switches back to a normal task."),
            "whenIdle" to flagField("If true, run only while no foreground task is active; the watchdog retries while busy."),
            "executionWindow" to textField("When model work may run: anytime (default), deepseek_off_peak, or custom. Due runs wait for the next opening; run_now and fixed reminders bypass it.", listOf("anytime", "deepseek_off_peak", "custom")),
            "executionStart" to textField("With custom: local window start HH:mm. Windows may cross midnight."),
            "executionEnd" to textField("With custom: local window end HH:mm, or 24:00. Must differ from executionStart."),
            "executionZone" to textField("With custom: IANA time zone; defaults to the device's zone. DeepSeek off-peak always uses UTC and avoids weekday 01:00-04:00 and 06:00-10:00 peak hours; weekends are all day."),
            "enabled" to flagField("create only: false saves the new plan paused. edit and reschedule never turn a plan on or off; use op=pause/resume for that."),
        )
    }
}
