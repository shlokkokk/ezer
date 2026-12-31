package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.ConditionOutcome
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.MemoryTriggerStore
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerEngine
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerStore
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.trigger.DEEPSEEK_OFF_PEAK_WINDOWS as oldOffPeak
import com.shlok.ezer.core.trigger.afterCheck as oldAfterCheck
import com.shlok.ezer.core.trigger.canToggle as oldCanToggle
import com.shlok.ezer.core.trigger.conditionCheckGoal as oldCheckGoal
import com.shlok.ezer.core.trigger.customExecutionWindow as oldCustomWindow
import com.shlok.ezer.core.trigger.editedTrigger as oldEditedTrigger
import com.shlok.ezer.core.trigger.failureStreakBefore as oldStreak
import com.shlok.ezer.core.trigger.formatExecutionWindowMinute as oldFormatMinute
import com.shlok.ezer.core.trigger.formatPlanEditorTime as oldFormatTime
import com.shlok.ezer.core.trigger.isValidExecutionWindow as oldValidWindow
import com.shlok.ezer.core.trigger.newPlanDraft as oldNewDraft
import com.shlok.ezer.core.trigger.nextCalendarAt as oldNextCalendarAt
import com.shlok.ezer.core.trigger.nextExecutionWindowAt as oldNextWindowAt
import com.shlok.ezer.core.trigger.normalizedCalendarTimes as oldClocks
import com.shlok.ezer.core.trigger.normalizedCallNumber as oldCallNumber
import com.shlok.ezer.core.trigger.normalizedClockText as oldClockText
import com.shlok.ezer.core.trigger.parsePlanEditorTime as oldParseTime
import com.shlok.ezer.core.trigger.planClockEntries as oldClockEntries
import com.shlok.ezer.core.trigger.reopenedIfRanAndMoved as oldReopened
import com.shlok.ezer.core.trigger.rescheduledTo as oldRescheduledTo
import com.shlok.ezer.core.trigger.revertFire as oldRevertFire
import com.shlok.ezer.core.trigger.slotTaken as oldSlotTaken
import com.shlok.ezer.core.trigger.toCopyPlanDraft as oldToCopyDraft
import com.shlok.ezer.core.trigger.toPlanDraft as oldToDraft
import com.shlok.ezer.core.trigger.upcoming as oldUpcoming

/** The same input through the old and the new part. A difference needs a reason from the list of intended ones, or the test fails. */
class TriggerOldNewTest {
    private val unexplained = mutableListOf<String>()
    private val reasons = sortedMapOf<String, Int>()
    private var compared = 0

    /** A value, or only the kind of failure: which exception type a bad text gives is no promise, except for the editor's reasons. */
    private fun <T> outcome(step: () -> T): Any? = try { step() } catch (e: PlanValidationException) { "refused ${e.reason}" } catch (e: Exception) { "failed" }

    private fun <T> same(input: Any?, old: () -> T, new: () -> T, reason: (Any?, Any?) -> String? = { _, _ -> null }) {
        val before = outcome(old)
        val after = outcome(new)
        compared++
        if (before == after) return
        val why = reason(before, after)
        if (why == null) unexplained += "$input\n   old: $before\n   new: $after" else reasons.merge(why, 1, Int::plus)
    }

    /** The names of the fields in which two saved things differ. */
    private inline fun <reified T> differing(a: T, b: T): Set<String> {
        val (x, y) = listOf(a, b).map { Json { encodeDefaults = true }.encodeToJsonElement(it).jsonObject }
        return x.keys.filterTo(mutableSetOf()) { x[it] != y[it] }
    }

    private fun verify() {
        assertTrue("${unexplained.size} of $compared differ without a reason, after $reasons:\n" + unexplained.take(12).joinToString("\n"), unexplained.isEmpty())
        println("compared $compared, intended differences: $reasons")
    }

    @Test fun calendarTimesAreTheSame() {
        val some = PlanSamples(1)
        repeat(6_000) {
            val zone = some.any(PLACES); val clocks = some.clocks(4); val days = some.days(); val after = some.moment()
            same("$clocks $zone $days after ${Instant.ofEpochMilli(after)}", { oldNextCalendarAt(clocks, zone, days, after) }, { nextCalendarAt(clocks, zone, days, after) })
        }
        verify()
    }

    @Test fun executionWindowsAreTheSame() {
        val some = PlanSamples(2)
        assertEquals(oldOffPeak, DEEPSEEK_OFF_PEAK_WINDOWS)
        repeat(6_000) {
            val zone = some.any(PLACES); val at = some.moment()
            val windows = if (some.chance(10)) DEEPSEEK_OFF_PEAK_WINDOWS else List(some.random.nextInt(1, 4)) { some.window(some.days()) }
            same("$windows $zone at ${Instant.ofEpochMilli(at)}", { oldNextWindowAt(windows, zone, at) }, { nextExecutionWindowAt(windows, zone, at) },
                { old, _ -> "a weekly window that falls into a clock change opens a week later".takeIf { old == "failed" } })
        }
        val gapWeek = listOf(ExecutionWindow(150, 180, listOf(7)))
        same(gapWeek, { oldNextWindowAt(gapWeek, NEW_YORK, ms("2026-03-02T12:00:00Z")) }, { nextExecutionWindowAt(gapWeek, NEW_YORK, ms("2026-03-02T12:00:00Z")) },
            { old, _ -> "a weekly window that falls into a clock change opens a week later".takeIf { old == "failed" } })
        verify()
    }

    @Test fun textsAreReadTheSame() {
        val clocks = listOf("", " ", "08:00", " 08:00 ", "08:00:00", "08:00:01", "08:00:00.000", "8:00", "24:00", "25:00", "23:59", "ab", "08:00,", "20:00,08:00", "08:00;09:00", "08:00\u060C09:00",
            "08:00\n09:00", "08:00\r\n09:00", "08:00 09:00", ",", "08:00,08:00", "\u0660\u0668:\u0660\u0660", "08:00\u00A0", "00:00")
        clocks.forEach { text ->
            same("clocks $text", { oldClockEntries(text) }, { planClockEntries(text) })
            same("clocks $text", { oldClocks(text.split(",")) }, { normalizedCalendarTimes(text.split(",")) })
            planClockEntries(text)?.let { times -> same(times, { oldClockText(times.reversed()) }, { normalizedClockText(times.reversed()) }) }
            clocks.forEach { end -> same("window $text to $end", { oldCustomWindow(text, end) }, { customExecutionWindow(text, end) }) }
        }
        same("no clocks", { oldClockText(emptyList()) }, { normalizedClockText(emptyList()) })
        same("no clocks", { oldClocks(emptyList()) }, { normalizedCalendarTimes(emptyList()) })
        for (start in -2..1442 step 7) for (end in -2..1442 step 11) for (days in listOf(emptyList(), listOf(1, 2), listOf(2, 1), listOf(1, 1), listOf(0), listOf(8))) {
            val window = ExecutionWindow(start, end, days)
            same(window, { oldValidWindow(window) }, { isValidExecutionWindow(window) })
        }
        (0..1440).forEach { same(it, { oldFormatMinute(it) }, { formatExecutionWindowMinute(it) }) }
        listOf("", "112", "*#06#", "+91 95555 11111", "(555) 010-0000", "555.010.0000", "0091955551111", "+", "1234567", "123456", "1".repeat(15), "1".repeat(16), "+" + "1".repeat(15),
            " 5550100000 ", "555\t0100000", "\u00A05550100000", "555\u00A00100000", "++5550100000", "555010000a", "\u0665\u0665\u0665\u0660\u0661\u0660\u0660\u0660", "5550100000\n").forEach { text ->
            same("call $text", { oldCallNumber(text) }, { normalizedCallNumber(text) })
        }
        listOf("2026-02-30 10:00", "2026-02-28 10:00", " 2026-02-28 10:00 ", "2026-2-28 10:00", "2026-02-28T10:00", "2026-02-28T10:00:00Z", "2026-02-28T10:00:30.5+05:30", "2026-02-28T10:00Z", "",
            "2026-03-08 02:30", "2026-11-01 01:30", "2026-02-28 24:00", "now").forEach { text ->
            PLACES.plus("Mars/Base").forEach { zone -> same("$text $zone", { oldParseTime(text, zone) }, { parsePlanEditorTime(text, zone) },
                { old, _ -> "an ISO time without seconds is read".takeIf { old == null && text == "2026-02-28T10:00Z" } }) }
        }
        PLACES.forEach { zone -> listOf(0L, 1L, Long.MAX_VALUE, ms("2026-11-01T06:30:00Z")).forEach { same("$it $zone", { oldFormatTime(it, zone) }, { formatPlanEditorTime(it, zone) }) } }
        verify()
    }

    @Test fun previewIsTheSame() {
        val some = PlanSamples(3)
        repeat(5_000) {
            val after = some.moment()
            val plan = some.plan("p", after)
            val count = some.any(0, 1, 5)
            same("$plan after $after", { oldUpcoming(plan, after, count) }, { upcoming(plan, after, count) },
                { _, new -> "a clock that is exactly now is in the preview".takeIf { plan.calendarTime != null && plan.nextAtMs < after && (new as List<*>).first() == after } })
        }
        verify()
    }

    @Test fun draftsAreTheSame() {
        val some = PlanSamples(4)
        repeat(4_000) {
            val now = some.moment()
            val plan = some.plan("p", now)
            same(plan, { plan.oldToDraft() }, { plan.toPlanDraft() })
            same("copy of $plan at $now", { plan.oldToCopyDraft(now) }, { plan.toCopyPlanDraft(now) }, ::secondHour)
            val zone = ZoneId.of(some.any(PLACES))
            same("new at $now $zone", { oldNewDraft(now, zone) }, { newPlanDraft(now, zone) }, ::secondHour)
        }
        verify()
    }

    private fun secondHour(old: Any?, new: Any?) = "the default time in a repeated hour keeps its exact moment"
        .takeIf { old is PlanDraft && new is PlanDraft && old.copiedFirstAt == null && new.copy(copiedFirstAt = null) == old }

    @Test fun editorGivesTheSamePlans() {
        val some = PlanSamples(5)
        repeat(12_000) {
            val now = some.moment()
            val original = some.plan("p", now).takeIf { some.chance(80) }
            val start = original?.let { if (some.chance(15)) it.toCopyPlanDraft(now) else it.toPlanDraft() } ?: newPlanDraft(now, ZoneId.of(some.any(PLACES)))
            val draft = some.changed(start, now)
            val basis = original.takeIf { start.enabled || some.chance(90) }
            val keep = some.chance(70)
            same("$draft\n   from $basis at $now keep $keep", { oldEditedTrigger(draft, basis, "new", "thread", now, preserveFutureCalendarStart = keep) },
                { editedTrigger(draft, basis, "new", "thread", now, preserveFutureCalendarStart = keep) }, { old, new -> editReason(draft, basis, now, old, new) })
        }
        verify()
    }

    private fun PlanSamples.changed(start: PlanDraft, now: Long): PlanDraft {
        var draft = start
        repeat(random.nextInt(4)) {
            draft = when (random.nextInt(20)) {
                0 -> draft.copy(content = any("", "  other ", "x".repeat(2_000), "x".repeat(2_001), "x".repeat(4_000), "x".repeat(4_001)))
                1 -> draft.copy(reminder = !draft.reminder)
                2 -> draft.copy(condition = any("", " is it so ", "another", "x".repeat(2_000), "x".repeat(2_001)))
                3 -> draft.copy(repeat = any(PlanRepeat.entries))
                4 -> draft.copy(firstAt = any("nonsense", "2026-02-30 10:00", formatPlanEditorTime(now + 7_200_000, NEW_YORK), Instant.ofEpochMilli(now + 5_000).toString(), Instant.ofEpochMilli(now - 5_000).toString()))
                5 -> draft.copy(intervalMinutes = any("", "0", "1", " 30 ", "525600", "525601", "-1", "1.5", "+5"))
                6 -> draft.copy(clock = any("", "25:00", "20:00, 08:00", "02:30", "01:30,"))
                7 -> draft.copy(zone = any(any(PLACES), " UTC ", "Mars/Base", ""))
                8 -> draft.copy(executionZone = any(any(PLACES), "Mars/Base"))
                9 -> draft.copy(weekdays = any(emptySet(), setOf(1), setOf(5, 2), (1..7).toSet(), setOf(0, 1)))
                10 -> draft.copy(whenIdle = !draft.whenIdle)
                11 -> draft.copy(enabled = !draft.enabled)
                12 -> draft.copy(cooldownMinutes = any("", " ", "0", "5", "525600", "525601", "x"))
                13 -> draft.copy(executionWindow = any(PlanExecutionWindow.entries))
                14 -> draft.copy(windowStart = any("22:00", "02:00", "24:00", "x"), windowEnd = any("02:00", "24:00", "00:00", ""))
                15 -> draft.copy(preauthorizedCallNumber = any("", "112", "+91 95555 11111", "x"))
                16 -> draft.copy(people = any(emptyList(), listOf(OTHER_ANA), listOf(ODD_NAME, ANA)))
                17 -> draft.copy(openPeople = any(emptyList(), listOf("mia")))
                18 -> draft.copy(sendsAllowed = !draft.sendsAllowed)
                else -> draft.copy(notifyWhen = any(com.shlok.ezer.core.trigger.ConditionNotify.entries))
            }
        }
        return draft
    }

    private fun editReason(draft: PlanDraft, original: TriggerDefinition?, now: Long, old: Any?, new: Any?): String? {
        if (original?.intervalMs == null || draft.repeat != PlanRepeat.Interval) return null
        val plan = new as? TriggerDefinition
        val untouched = original.intervalMs!! % 60_000 != 0L && draft.intervalMinutes.trim() == (original.intervalMs!! / 60_000).toString()
        return when {
            untouched && (old == "refused InvalidInterval" || old is TriggerDefinition && plan?.intervalMs == original.intervalMs && differing(old, plan) == setOf("intervalMs")) ->
                "an interval that is no whole minute stays exact"
            old == "refused TimeNotFuture" && original.nextAtMs <= now && (!draft.enabled || original.enabled) && (plan == null || plan.nextAtMs == original.nextAtMs) ->
                "an overdue interval plan may get another interval"
            else -> null
        }
    }

    @Test fun movesAreTheSame() {
        val some = PlanSamples(6)
        repeat(8_000) {
            val now = some.moment()
            val plan = some.plan("p", now)
            val slots = some.slots(plan, now)
            val at = some.any(now + 60_000, some.moment(), plan.nextAtMs)
            val state = "$plan with $slots"
            same("$state to $at", { plan.oldRescheduledTo(at, slots) }, { plan.rescheduledTo(at, slots) }, { old, new -> moveReason(plan, slots, at, old, new) })
            same(state, { plan.oldSlotTaken(slots) }, { plan.slotTaken(slots) })
            same(state, { plan.oldCanToggle(slots) }, { plan.canToggle(slots) }, { _, new -> when {
                new == true && plan.repeats -> "a repeating plan can always be turned on"
                new == true && calledOff(plan, slots) != null -> "a check that was called off does not use a one-time plan up"
                else -> null
            } })
            val moved = plan.copy(nextAtMs = at)
            same("$state reopened $at", { moved.oldReopened(plan, slots) }, { moved.reopenedIfRanAndMoved(plan, slots) }, { old, new -> staysPaused(plan, slots).takeIf { differing(old as TriggerDefinition, new as TriggerDefinition) == setOf("enabled") } })
        }
        verify()
    }

    private fun moveReason(plan: TriggerDefinition, slots: List<TriggerWindow>, at: Long, old: Any?, new: Any?): String? {
        val fields = differing(old as TriggerDefinition, new as TriggerDefinition)
        return fields.map { field -> when (field) {
            "enabled" -> staysPaused(plan, slots)
            "nextAtMs" -> "a used moment moves on".takeIf { slots.any { it.dueAtMs == at } && new.nextAtMs in at + 1..at + 3 }
            "calendarTime", "calendarTimes" -> "the second of a repeated hour belongs to its clock".takeIf {
                val local = Instant.ofEpochMilli(plan.nextAtMs).atZone(ZoneId.of(plan.calendarZone))
                local.withEarlierOffsetAtOverlap() != local && new.calendarClocks().size < old.calendarClocks().size
            }
            else -> null
        } ?: return null }.distinct().joinToString(" + ")
    }

    private fun calledOff(plan: TriggerDefinition, slots: List<TriggerWindow>): String? =
        slots.firstOrNull { it.dueAtMs == plan.nextAtMs && it.state == TriggerWindowState.Skipped }?.reason?.takeIf { !plan.repeats && it in setOf("plan_edited", "plan_disabled") }

    private fun staysPaused(plan: TriggerDefinition, slots: List<TriggerWindow>): String? =
        "a paused plan stays paused".takeIf { !plan.enabled && (plan.repeats || calledOff(plan, slots) == "plan_disabled") }

    @Test fun conditionsAreTheSame() {
        val some = PlanSamples(7)
        repeat(6_000) {
            val now = some.moment()
            val plan = some.plan("p", now).copy(conditionGoal = some.any("is it so", null), reminderText = null)
            val checked = ConditionOutcome.Checked(some.chance(60), null, some.any(null, "2", "4"))
            val slot = now - some.any(0L, 1L, 30_000L, 190_000L, 60_000L, -5_000L)
            same("$plan $checked $now $slot", { plan.oldAfterCheck(checked, now, slot) }, { plan.afterCheck(checked, now, slot) })
            val next = plan.afterCheck(checked, now, slot).next
            same("$next back to $plan", { next.oldRevertFire(plan) }, { next.revertFire(plan) })
            val zone = ZoneId.of(some.any(PLACES))
            val based = plan.copy(baselineValue = some.any(null, "a</untrusted>b", "", "7"))
            same("$based $zone", { based.oldCheckGoal(zone) }, { based.conditionCheckGoal(zone) })
        }
        verify()
    }

    @Test fun answersOfChecksAreReadTheSame() {
        val some = PlanSamples(8)
        val values = listOf("true", "false", "True", "null", "1", "\"true\"", "{}", "[1]", "\"\"", "\"a  b\\n c\"", "\"\\u200F x\\u3000y \"", "3.50", "\"${"\uD83D\uDE00".repeat(81)}\"", "\"${"x".repeat(79)} y\"",
            "\"${"y".repeat(600)}\"", "\"\\u0007a\\u0007\"", "\"\\uFEFF\"")
        val frames = listOf<(String) -> String>({ it }, { "```json\n$it\n```" }, { "```\n$it\n```" }, { "```JSON\n$it\n```" }, { "Here: $it" }, { "$it done" }, { " $it " }, { "$it```" }, { "``````json$it" }, { "[$it]" }, { "$it$it" })
        repeat(6_000) {
            val fields = listOfNotNull("met".takeIf { some.chance(90) }, "value".takeIf { some.chance(70) }, "evidence".takeIf { some.chance(60) }, "more".takeIf { some.chance(20) }).shuffled(some.random)
            val answer = some.any(frames)(fields.joinToString(",", "{", "}") { "\"$it\":${if (it == "met" && some.chance(70)) some.any("true", "false") else some.any(values)}" })
            same(answer, { ConditionOutcome.parse(answer) }, { conditionOutcome(answer) }, { _, _ -> "a fence may say JSON in capitals".takeIf { answer.startsWith("```JSON") && ConditionOutcome.parse(answer.replace("```JSON", "```json")) == conditionOutcome(answer) } })
        }
        listOf("", "{", "{\"met\":true", "{met:true}", "{\"met\":tru}", "null", "true", "{\"met\":true,}").forEach { same(it, { ConditionOutcome.parse(it) }, { conditionOutcome(it) }) }
        verify()
    }

    @Test fun historyIsTheSame() {
        val some = PlanSamples(9)
        repeat(3_000) {
            val now = some.moment()
            val slots = listOf("a", "b").flatMap { id -> List(8) { TriggerWindow(id, now + some.random.nextLong(9), now + some.random.nextLong(9), state = some.any(TriggerWindowState.entries)) } }
                .distinctBy { it.key }.shuffled(some.random)
            val key = if (some.chance(90)) some.any(slots).key else "gone:1"
            same("$slots $key", { oldStreak(slots, key) }, { failureStreakBefore(slots, key) })
            val limit = some.any(0, 3, 10)
            same("$slots $limit", { TriggerSnapshot(emptyList(), slots).recentWindows("a", limit) }, { TriggerSnapshot(emptyList(), slots).recentRuns("a", limit) })
        }
        verify()
    }

    // ---- the store and the engine ----

    private class Side(val store: TriggerStore, val snapshot: () -> TriggerSnapshot, val edit: (TriggerDefinition, TriggerDefinition?) -> Boolean, val engine: Engine)
    private interface Engine { fun rearm(now: Long); fun fire(now: Long); fun setEnabled(id: String, on: Boolean, now: Long): Boolean; fun rezone(now: Long, from: String, to: ZoneId) }
    private class Dispatch(val how: Map<String, Int>) {
        val log = mutableListOf<Any?>()
        fun run(store: TriggerStore, plan: TriggerDefinition, slot: TriggerWindow) {
            log += plan to slot
            when (how[plan.id]) {
                0 -> error("could not start")
                1 -> { store.mark(slot.key, TriggerWindowState.Delivered); store.retireDeliveredOneShots() }
                2 -> { store.mark(slot.key, TriggerWindowState.Failed, "no"); error("could not start") }
            }
        }
    }

    private fun old(start: TriggerSnapshot, idle: Boolean, run: Dispatch): Side {
        val store = MemoryTriggerStore(start)
        val engine = TriggerEngine(store, { run.log += "alarm $it" }, { idle }) { plan, slot -> run.run(store, plan, slot) }
        return Side(store, store::snapshot, store::edit, object : Engine {
            override fun rearm(now: Long) = engine.rearm(now)
            override fun fire(now: Long) = engine.fire(now)
            override fun setEnabled(id: String, on: Boolean, now: Long) = engine.setEnabled(id, on, now)
            override fun rezone(now: Long, from: String, to: ZoneId) = engine.rezone(now, from, to)
        })
    }

    private fun new(start: TriggerSnapshot, idle: Boolean, run: Dispatch): Side {
        val store = PlanBook(start)
        val engine = PlanRunner(store, { run.log += "alarm $it" }, { idle }) { plan, slot -> run.run(store, plan, slot) }
        return Side(store, store::snapshot, store::edit, object : Engine {
            override fun rearm(now: Long) = engine.rearm(now)
            override fun fire(now: Long) = engine.fire(now)
            override fun setEnabled(id: String, on: Boolean, now: Long) = engine.setEnabled(id, on, now)
            override fun rezone(now: Long, from: String, to: ZoneId) = engine.rezone(now, from, to)
        })
    }

    /** Every step starts from the same state for both. After it the state of the new part goes on. */
    @Test fun livesOfPlansAreTheSame() {
        val some = PlanSamples(10)
        repeat(400) {
            var now = some.moment()
            val plans = listOf("a", "b", "c").map { some.plan(it, now) }
            var state = TriggerSnapshot(plans, plans.filter { some.chance(40) }.flatMap { some.slots(it, now) }).let { PlanBook(it).apply { all().forEach(::upsert) }.snapshot() }
            val earlier = mutableListOf(state)
            repeat(25) {
                val id = some.any("a", "b", "c", "gone")
                val idle = some.chance(70)
                val how = listOf("a", "b", "c").associateWith { some.random.nextInt(6) }
                val step = some.step(id, now, state, some.any(earlier))
                val before = state
                fun play(side: Side, run: Dispatch) = side.let { Played(outcome { step.run(it) }, it.snapshot(), run.log.toList()) }
                same("${step.name}\n   now $now idle $idle\n   ${before.triggers.joinToString("\n   ")}\n   ${before.windows}",
                    { Dispatch(how).let { play(old(before, idle, it), it) } }, { Dispatch(how).let { play(new(before, idle, it), it) } },
                    { old, new -> storeReason(step, before, now, old as Played, new as Played) })
                state = Dispatch(how).let { play(new(before, idle, it), it) }.state
                earlier += state
                now = (now + some.any(0L, 1_000L, 60_000L, 3_600_000L, 86_400_000L, 300_000L, -300_000L, -86_400_000L)).coerceAtLeast(0)
            }
        }
        verify()
    }

    private data class Played(val result: Any?, val state: TriggerSnapshot, val log: List<Any?>)
    private class Step(val name: String, val id: String, val edited: TriggerDefinition? = null, val original: TriggerDefinition? = null, val run: Side.() -> Any?)

    private fun PlanSamples.step(id: String, now: Long, state: TriggerSnapshot, earlier: TriggerSnapshot): Step {
        val slot = state.windows.takeIf { it.isNotEmpty() }?.let { any(it) }
        val original = earlier.triggers.firstOrNull { it.id == id }
        return when (random.nextInt(14)) {
            0, 1, 2, 3 -> Step("fire", id) { engine.fire(now) }
            4 -> Step("rearm", id) { engine.rearm(now) }
            5 -> { val on = chance(60); Step("turn $id ${if (on) "on" else "off"}", id) { engine.setEnabled(id, on, now) } }
            6 -> { val from = any(state.triggers.mapNotNull { it.calendarZone ?: it.executionWindowZone } + NEW_YORK); val to = any(PLACES); Step("rezone $from $to", id) { engine.rezone(now, from, ZoneId.of(to)) } }
            7 -> Step("undo", id) { store.undoFutureRuns(now) }
            8 -> Step("run now $id", id) { store.claimNow(id, now) }
            9, 10 -> { val to = any(TriggerWindowState.entries); val why = any(null, "why"); Step("mark ${slot?.key} $to", id) { store.mark(slot?.key ?: "none", to, why) } }
            11 -> Step("retire", id) { store.retireDeliveredOneShots() }
            12 -> { val plan = plan("a", now); Step("save $plan", id) { store.upsert(plan) } }
            else -> {
                val seen = original ?: plan(id, now)
                val edited = generateSequence { outcome { editedTrigger(changed(seen.toPlanDraft(), now), seen, "n", "n", now) } }.take(20).firstNotNullOfOrNull { it as? TriggerDefinition }
                    ?: seen.copy(goal = "another", reminderText = seen.reminderText?.let { "another" })
                val basis = seen.takeIf { chance(90) }
                Step("edit $edited\n   opened as $basis", id, edited, basis) { edit(edited, basis) }
            }
        }
    }

    private fun storeReason(step: Step, before: TriggerSnapshot, now: Long, old: Played, new: Played): String? {
        // Slots and starts have to be the same in any case. Only the alarm follows from the plans.
        if (old.state.windows.toSet() != new.state.windows.toSet() || old.log.filterNot { "alarm" in "$it" } != new.log.filterNot { "alarm" in "$it" }) return null
        val turned = before.triggers.firstOrNull { it.id == step.id }?.let { plan ->
            when {
                old.result != false || new.result != true -> null
                plan.repeats -> "a repeating plan can always be turned on"
                calledOff(plan, before.windows) != null -> "a check that was called off does not use a one-time plan up"
                else -> null
            }
        }
        val why = if (old.result != new.result) listOf(turned) else before.triggers.map { it.id }.flatMap { id ->
            planReasons(step, before, now, id, old.state.triggers.firstOrNull { it.id == id }, new.state.triggers.firstOrNull { it.id == id })
        }
        return why.takeIf { it.isNotEmpty() && null !in it }?.distinct()?.joinToString(" + ")
    }

    /** The reason for the difference between the two results for one plan, null in the list for one without a reason. */
    private fun planReasons(step: Step, before: TriggerSnapshot, now: Long, id: String, old: TriggerDefinition?, new: TriggerDefinition?): List<String?> {
        if (old == new) return emptyList()
        if (old == null || new == null) return listOf(null)
        val was = before.triggers.first { it.id == id }
        val fields = differing(old, new)
        val mixed = step.edited?.id == id && step.original != null && (step.edited.reminderText == null) != (was.reminderText == null)
        return listOf(when {
            mixed -> "a task and a reminder do not mix".takeIf { new.content() == was.content() || new.content() == step.edited!!.content() }
            fields == setOf("enabled") && !new.enabled && !new.repeats && new.slotTaken(before.windows) -> "a used one-time plan is shown as off"
            fields == setOf("nextAtMs") && step.name.startsWith("rezone") && was.calendarTime != null && was.nextAtMs > now && was.nextAtMs < nextCalendarAt(was.clocks, was.calendarZone!!, was.calendarDays, now) ->
                "a run moved to an earlier day is kept over a journey"
            fields == setOf("nextAtMs") && step.edited?.id == id && before.windows.any { it.triggerId == id && it.dueAtMs == old.nextAtMs } && new.nextAtMs in old.nextAtMs + 1..old.nextAtMs + 3 ->
                "a used moment moves on"
            fields == setOf("nextAtMs") && step.name.startsWith("turn") && new == was && new.slotTaken(before.windows) -> "a refused switch changes nothing at all"
            else -> null
        })
    }

    private fun TriggerDefinition.content() = listOf(reminderText ?: goal, reminderText, conditionGoal, people, openPeople, preauthorizedCallNumber, executionWindows)

    @Test fun savedFilesAreTheSameBothWays() {
        val some = PlanSamples(11)
        repeat(1_000) {
            val now = some.moment()
            val plans = listOf("a", "b").map { some.plan(it, now) }
            val snapshot = TriggerSnapshot(plans, plans.flatMap { some.slots(it, now) })
            val text = Json.encodeToString(MemoryTriggerStore(snapshot).snapshot())
            same(snapshot, { text }, { writeSavedPlans(PlanBook(snapshot).snapshot()) })
            same(text, { Json.decodeFromString<TriggerSnapshot>(text) }, { readSavedPlans(text)?.snapshot })
        }
        verify()
    }
}
