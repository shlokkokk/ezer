package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.person.Chosen
import com.shlok.ezer.core.person.PeoplePort
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.DEEPSEEK_OFF_PEAK_WINDOWS
import com.shlok.ezer.core.trigger.DEEPSEEK_OFF_PEAK_ZONE
import com.shlok.ezer.core.trigger.EditedSchedule
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.ScheduleAdmin
import com.shlok.ezer.core.trigger.Scheduled
import com.shlok.ezer.core.trigger.TriggerDefinition
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** Making and looking after plans: what is saved and what is answered, side by side. */
class ScheduleOldNewTest {
    private val zone = java.util.TimeZone.getDefault()
    @org.junit.Before fun away() = java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Berlin"))
    @org.junit.After fun home() = java.util.TimeZone.setDefault(zone)

    private val far = Instant.parse("2099-01-01T08:00:30Z").toEpochMilli()
    private val max = Person("Max", listOf("+91 95555 55555"), "7")
    private val plain = TriggerDefinition("p", "chat", "text max good night", far)
    private val plans = listOf(
        plain, plain.copy(intervalMs = 5_400_000), plain.copy(calendarTime = "08:00", calendarZone = "UTC", nextAtMs = Instant.parse("2099-01-01T08:00:00Z").toEpochMilli()),
        plain.copy(calendarTime = "08:00", calendarTimes = listOf("08:00", "20:00"), calendarZone = "Asia/Kolkata", calendarDays = listOf(1, 5), enabled = false),
        plain.copy(conditionGoal = "it rains", cooldownMs = 3_600_000, notifyWhen = ConditionNotify.EachTimeMet, lastConditionMet = true, lastValue = "3 <b>", baselineValue = "2", baselineAtMs = 5),
        plain.copy(reminderText = "Good night"), plain.copy(goal = "Good night", reminderText = "Good night", enabled = false), plain.copy(nextAtMs = 1000, enabled = false), plain.copy(nextAtMs = 1000, intervalMs = 60_000),
        plain.copy(people = listOf(max), openPeople = listOf("leo"), sendsAllowed = true, preauthorizedCallNumber = "+12025550123", idleOnly = true),
        plain.copy(executionWindowZone = DEEPSEEK_OFF_PEAK_ZONE, executionWindows = DEEPSEEK_OFF_PEAK_WINDOWS), plain.copy(executionWindowZone = "Asia/Tokyo", executionWindows = listOf(ExecutionWindow(1320, 120))),
        plain.copy(calendarTime = "09:00", calendarZone = "Mars/Base", enabled = false),
    )

    private class Admin(var plan: TriggerDefinition, val onTime: Boolean = true, val ran: Boolean = false) : ScheduleAdmin {
        val log = ArrayList<String>()
        private fun mine(threadId: String, id: String) = plan.threadId == threadId && plan.id == id
        override fun list(threadId: String) = listOf(plan).filter { it.threadId == threadId }
        override fun setEnabled(threadId: String, id: String, enabled: Boolean) = (mine(threadId, id) && !ran).also { if (it) plan = plan.copy(enabled = enabled); log += "on $enabled" }
        override fun remove(threadId: String, id: String) = mine(threadId, id).also { log += "remove" }
        override fun reschedule(threadId: String, id: String, atMs: Long) = mine(threadId, id).also { if (it) plan = plan.copy(nextAtMs = atMs) }
        override fun runNow(threadId: String, id: String) = mine(threadId, id).also { log += "run" }
        override fun edit(threadId: String, id: String, change: (TriggerDefinition) -> TriggerDefinition) = if (!mine(threadId, id)) null else { plan = change(plan); log += "edit"; EditedSchedule(plan, Scheduled(onTime)) }
    }

    private object Contacts : PeoplePort {
        override suspend fun contacts() = listOf(Person("Max", listOf("+91 95555 55555"), "7"), Person("Leo Hill", listOf("111 222 333"), "8"), Person("Leo Lake", listOf("111 222 444"), "9"))
        override fun remembered(said: String, app: String) = null
        override fun remember(said: String, app: String, chosen: Chosen) = Unit
        override fun question(said: String, similar: Boolean, text: String) = "Which $said?"
        override fun option(person: Person) = person.name
        override val nobody = "None"
        override fun alwaysSend(people: List<Person>) = Triple("Always?", "Yes", "No")
        override fun secret(text: String) = Triple("Secret?", "Yes", "No")
        override fun outside(to: String, text: String) = Triple("Outside?", "Yes", "No")
    }

    private inner class Pair2(plan: TriggerDefinition?, thread: String? = "chat", onTime: Boolean = true, ran: Boolean = false, val told: Boolean = false, can: Boolean = true) {
        val before = plan?.let { Admin(it, onTime, ran) }; val now = plan?.let { Admin(it, onTime, ran) }
        var made: TriggerDefinition? = null; var madeNow: TriggerDefinition? = null
        private val old = toolDispatcher(FakeScreen(), conversationId = thread, scheduleTrigger = if (can) { p -> made = p; Scheduled(onTime, told) } else null, scheduleAdmin = before, utterances = UserUtterances(), people = Contacts)
        val guard get() = old.ctx.persons
        val both = OldNew(old, listOf(ScheduleTool(PlanDesk(thread, if (can) { p -> madeNow = p; Scheduled(onTime, told) } else null, now, { old.ctx.persons }, { false }))), ::same)

        /** An id is new each time. Moments that depend on the clock of the test may differ by seconds. A refusal now also says so in the usual way. */
        private fun same(r: ToolExecution): ToolExecution {
            var o: Map<String, kotlinx.serialization.json.JsonElement> = r.content
            if ("reason" in o) o = o - "ok" - "error" - "message" - "recoverable"
            if ("scheduled" in o) o = o - "triggerId"
            return ToolExecution(JsonObject(o.toSortedMap().mapValues { (k, v) -> if (k == "upcoming") soon(v) else if (k == "plans") kotlinx.serialization.json.JsonArray((v as kotlinx.serialization.json.JsonArray).map { JsonObject((it as JsonObject).toSortedMap()) }) else v }), committed = r.committed)
        }

        private fun soon(times: kotlinx.serialization.json.JsonElement) = kotlinx.serialization.json.JsonPrimitive(times.toString().replace(Regex("\\.[0-9]+Z"), "Z"))

        suspend fun call(args: String) {
            both.call("schedule_task", args)
            val (a, b) = listOf("${made?.copy(id = "x")} ${before?.plan} ${before?.log}", "${madeNow?.copy(id = "x")} ${now?.plan} ${now?.log}")
            if (a != b) both.differences += "schedule_task $args SAVED\n  - $a\n  + $b"
            made = null; madeNow = null
        }
    }

    @Test fun `new plans are the same`() = runTest {
        val p = Pair2(null)
        p.both.sheets()
        val times = listOf("", "\"at\":\"2099-01-01T08:00:30Z\"", "\"at\":\"2099-01-01T08:00+05:30\"", "\"at\":\"2000-01-01T08:00:00Z\"", "\"at\":\"tomorrow\"", "\"at\":\"2099-01-01T08:00:30Z\",\"intervalMinutes\":90", "\"at\":\"2000-01-01T08:00:00Z\",\"intervalMinutes\":60",
            "\"intervalMinutes\":60", "\"intervalMinutes\":0", "\"intervalMinutes\":525601", "\"repeatAt\":\"08:00\"", "\"repeatAt\":\"8:00\"", "\"repeatAt\":\"25:00\"", "\"repeatAt\":\"\"", "\"repeatTimes\":[\"20:00\",\"08:00\",\"20:00\"]", "\"repeatTimes\":[]", "\"repeatTimes\":[\"x\"]",
            "\"repeatAt\":\"08:00\",\"repeatTimes\":[\"09:00\"]", "\"repeatAt\":\"08:00\",\"intervalMinutes\":5", "\"repeatAt\":\"08:00\",\"repeatZone\":\"Asia/Kolkata\"", "\"repeatAt\":\"08:00\",\"repeatZone\":\"Mars/Base\"", "\"repeatAt\":\"08:00\",\"weekdays\":[\"MON\",\"fri\",\"MON\"]",
            "\"repeatAt\":\"08:00\",\"weekdays\":[\"XXX\"]", "\"repeatAt\":\"08:00\",\"weekdays\":[]", "\"weekdays\":[\"MON\"],\"at\":\"2099-01-01T08:00:30Z\"", "\"repeatAt\":\"08:00\",\"repeatZone\":\"UTC\",\"at\":\"2099-01-08T08:00:00Z\"", "\"repeatAt\":\"08:00\",\"repeatZone\":\"UTC\",\"at\":\"2099-01-08T09:00:00Z\"",
            "\"repeatAt\":\"08:00\",\"at\":\"2000-01-01T08:00:00Z\"", "\"repeatZone\":\"Mars/Base\",\"at\":\"2099-01-01T08:00:30Z\"")
        for (t in times) p.call("{\"goal\":\"g\"" + (if (t.isEmpty()) "" else ",$t") + "}")
        val at = "\"goal\":\"g\",\"at\":\"2099-01-01T08:00:30Z\""
        for (m in listOf("\"reminder\":\"r\"", "\"reminder\":\"\"", "\"condition\":\"c\"", "\"condition\":\" \"", "\"condition\":\"c\",\"reminder\":\"r\"", "\"notifyWhen\":\"each_time_met\"", "\"condition\":\"c\",\"notifyWhen\":\"each_time_met\",\"cooldownMinutes\":5", "\"condition\":\"c\",\"notifyWhen\":\"zz\"", "\"cooldownMinutes\":5",
            "\"cooldownMinutes\":0", "\"condition\":\"c\",\"cooldownMinutes\":0", "\"whenIdle\":true", "\"enabled\":false", "\"executionWindow\":\"anytime\"", "\"executionWindow\":\"deepseek_off_peak\"", "\"executionWindow\":\"custom\"", "\"executionWindow\":\"zz\"", "\"executionWindow\":\"custom\",\"executionStart\":\"22:00\",\"executionEnd\":\"02:00\"",
            "\"executionWindow\":\"custom\",\"executionStart\":\"22:00\",\"executionEnd\":\"24:00\",\"executionZone\":\"Asia/Tokyo\"", "\"executionWindow\":\"custom\",\"executionStart\":\"22:00\",\"executionEnd\":\"22:00\"", "\"executionWindow\":\"custom\",\"executionStart\":\"22:00\",\"executionEnd\":\"23:00\",\"executionZone\":\"Mars\"",
            "\"executionWindow\":\"deepseek_off_peak\",\"reminder\":\"r\"", "\"executionStart\":\"22:00\"", "\"executionEnd\":\"22:00\"", "\"executionZone\":\"UTC\"", "\"executionWindow\":\"anytime\",\"executionZone\":\"UTC\"", "\"executionWindow\":\"anytime\",\"executionStart\":\"21:00\"", "\"executionWindow\":\"custom\",\"executionStart\":\"21:00\"", "\"to\":[\"max\"]", "\"to\":[\"max\",\"leo\",\"Max\"]", "\"to\":[]", "\"to\":[\"+1 202 555 0123\"]", "\"to\":[\"max\"],\"reminder\":\"r\"", "\"to\":\"max\"", "\"op\":\"create\"", "\"op\":\" create \"", "\"op\":\"zz\"", "\"op\":\"list\"")) p.call("{$at,$m}")
        for (c in listOf("{}", "{\"goal\":\" \"}", "{\"goal\":\"${"g".repeat(4001)}\",\"at\":\"2099-01-01T08:00:30Z\"}", "{\"goal\":\"g\",\"at\":\"2099-01-01T08:00:30Z\",\"reminder\":\"${"r".repeat(2001)}\"}", "{\"goal\":\"g\",\"at\":\"2099-01-01T08:00:30Z\",\"condition\":\"${"r".repeat(2001)}\"}")) p.call(c)
        // An empty field now means "not given", a time without seconds is a time, and a day counts once.
        p.both.expect("\"at\":\"2099-01-01T08:00+05:30\"", "\"repeatAt\":\"\"", "\"repeatTimes\":[]", "\"weekdays\":[]", "\"weekdays\":[\"MON\",\"fri\",\"MON\"]", "\"reminder\":\"\"", "\"condition\":\" \"", "\"op\":\" create \"", "\"op\":\"zz\"", "\"op\":\"list\"")
        for (q in listOf(Pair2(null, thread = null), Pair2(null, can = false), Pair2(null, onTime = false), Pair2(null, onTime = false, told = true))) { q.call("{$at}"); q.call("{}"); q.both.expect("unknown_tool") }
    }

    private val changes = listOf("\"goal\":\"new\"", "\"goal\":\"text max good night\"", "\"reminder\":\"new\"", "\"reminder\":\"\"", "\"goal\":\"a\",\"reminder\":\"b\"", "\"condition\":\"new\"", "\"condition\":\"\"", "\"condition\":\"it rains\"", "\"notifyWhen\":\"becomes_met\"", "\"notifyWhen\":\"zz\"", "\"cooldownMinutes\":0", "\"cooldownMinutes\":7",
        "\"condition\":\"c\",\"cooldownMinutes\":7,\"notifyWhen\":\"each_time_met\"", "\"whenIdle\":true", "\"whenIdle\":false", "\"enabled\":true", "\"enabled\":false", "\"at\":\"2099-02-01T08:00:30Z\"", "\"at\":\"2099-02-01T09:15:00+05:30\"", "\"at\":\"2000-02-01T09:15:00Z\"", "\"at\":\"zz\"", "\"intervalMinutes\":0", "\"intervalMinutes\":90", "\"intervalMinutes\":7,\"at\":\"2099-02-01T08:00:30Z\"",
        "\"repeatAt\":\"08:00\"", "\"repeatAt\":\"10:00\"", "\"repeatAt\":\"\"", "\"repeatAt\":\"\",\"at\":\"2099-02-01T08:00:30Z\"", "\"repeatAt\":\"25:00\"", "\"repeatTimes\":[\"10:00\",\"07:00\"]", "\"repeatTimes\":[]", "\"repeatAt\":\"08:00\",\"intervalMinutes\":5", "\"repeatAt\":\"08:00\",\"repeatTimes\":[\"09:00\"]", "\"repeatAt\":\"08:00\",\"at\":\"2099-02-01T08:00:30Z\"",
        "\"repeatZone\":\"Asia/Tokyo\"", "\"repeatZone\":\"Mars/Base\"", "\"weekdays\":[]", "\"weekdays\":[\"MON\"]", "\"weekdays\":[\"XX\"]", "\"repeatAt\":\"08:00\",\"weekdays\":[\"TUE\"]", "\"executionWindow\":\"anytime\"", "\"executionWindow\":\"deepseek_off_peak\"", "\"executionWindow\":\"custom\",\"executionStart\":\"22:00\",\"executionEnd\":\"02:00\"", "\"executionWindow\":\"custom\"",
        "\"executionWindow\":\"custom\",\"executionStart\":\"bad\",\"executionEnd\":\"02:00\"", "\"executionStart\":\"21:00\"", "\"executionEnd\":\"03:00\"", "\"executionZone\":\"Asia/Dubai\"", "\"executionWindow\":\"zz\"", "\"to\":[\"max\"]", "\"to\":[]", "\"to\":[\"leo\"]", "\"to\":[\"leo\"],\"goal\":\"new\"", "\"goal\":\" \"", "\"x\":1")

    @Test fun `changed plans are the same`() = runTest {
        val all = ArrayList<String>()
        for (plan in plans) for (c in changes) Pair2(plan, onTime = plan.intervalMs == null).run { call("{\"op\":\"edit\",\"triggerId\":\"p\",$c}"); all += both.differences.map { "$it\n  ${plan.toString().take(600)}" } }
        assertEquals("", all.joinToString("\n\n"))
    }

    @Test fun `a plan whose moment has passed is not turned on`() = runTest {
        val p = Pair2(plain.copy(nextAtMs = 1000, enabled = false))
        val answer = p.both.new("schedule_task", "{\"op\":\"resume\",\"triggerId\":\"p\"}")
        assertEquals("time_passed", answer.content["reason"].toString().trim('"'))
        assertEquals(emptyList<String>(), p.now!!.log)
        assertEquals(false, p.now.plan.enabled)
    }

    @Test fun `nobody is asked about people for a plan that cannot be`() = runTest {
        var asked = 0
        val guard = Pair2(null).guard
        val tool = ScheduleTool(PlanDesk("chat", { Scheduled(true) }, Admin(plain), { guard }, { asked++; false }))
        val both = OldNew(toolDispatcher(FakeScreen()), listOf(tool))
        both.new("schedule_task", "{\"goal\":\"g\",\"at\":\"2000-01-01T08:00:00Z\",\"to\":[\"max\"]}")
        both.new("schedule_task", "{\"op\":\"edit\",\"triggerId\":\"p\",\"executionWindow\":\"zz\",\"to\":[\"max\"]}")
        assertEquals(0, asked)
        both.new("schedule_task", "{\"goal\":\"g\",\"at\":\"2099-01-01T08:00:00Z\",\"to\":[\"max\"]}")
        assertEquals(1, asked)
    }

    @Test fun `looking after plans is the same`() = runTest {
        val all = ArrayList<String>()
        for (plan in plans) for (ran in listOf(false, true)) for (c in listOf("{\"op\":\"list\"}") + listOf("pause", "resume", "delete", "run_now", "reschedule", "edit", "zz").flatMap { op -> listOf("", ",\"triggerId\":\"p\"", ",\"triggerId\":\"no\"", ",\"triggerId\":\"p\",\"at\":\"2099-02-01T08:00:30Z\"", ",\"triggerId\":\"p\",\"at\":\"2000-02-01T08:00:30Z\"",
            ",\"triggerId\":\"no\",\"at\":\"2099-02-01T08:00:30Z\"", ",\"triggerId\":\"p\",\"at\":\"zz\"").map { "{\"op\":\"$op\"$it}" } }) Pair2(plan, ran = ran).run { call(c); all += both.differences.filterNot { plan.nextAtMs == 1000L && !plan.enabled && "resume" in c }.map { "$it\n  ${plan.toString().take(600)}" } }
        assertEquals("", all.joinToString("\n\n"))
    }
}
