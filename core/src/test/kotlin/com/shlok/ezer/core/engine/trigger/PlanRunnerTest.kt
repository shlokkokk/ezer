package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.CONDITION_PLAN_DISABLED
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerStore
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import com.shlok.ezer.core.trigger.TriggerWindowState.ActionDispatched
import com.shlok.ezer.core.trigger.TriggerWindowState.Claimed
import com.shlok.ezer.core.trigger.TriggerWindowState.Delivered
import com.shlok.ezer.core.trigger.TriggerWindowState.Dispatched
import com.shlok.ezer.core.trigger.TriggerWindowState.Failed
import com.shlok.ezer.core.trigger.TriggerWindowState.Skipped
import com.shlok.ezer.core.trigger.TriggerWindowState.Unknown
import java.io.IOException
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanRunnerTest {
    private val now = ms("2026-06-08T09:00:00Z")
    private val day = 86_400_000L
    private val once = TriggerDefinition("p", "chat", "goal", now)
    private val hourly = once.copy(intervalMs = 3_600_000)
    private val nine = daily(listOf("09:00"), "UTC", now)
    private val nightOnly = listOf(ExecutionWindow(1320, 120))

    private class Phone(plans: List<TriggerDefinition>, slots: List<TriggerWindow> = emptyList()) {
        val book = PlanBook(TriggerSnapshot(plans, slots))
        val alarms = mutableListOf<Long?>()
        val runs = mutableListOf<TriggerWindow>()
        var idle = true
        var onRun: (TriggerDefinition, TriggerWindow) -> Unit = { _, _ -> }
        fun runner(store: TriggerStore = book) = PlanRunner(store, { alarms += it }, { idle }) { plan, slot -> runs += slot; onRun(plan, slot) }
        fun plan(id: String = "p") = book.get(id)!!
        fun state(id: String = "p") = book.windows().last { it.triggerId == id }.state
        fun end(state: TriggerWindowState = Delivered, id: String = "p") = book.mark(book.windows().last { it.triggerId == id }.key, state)
    }

    private fun phone(vararg plans: TriggerDefinition, slots: List<TriggerWindow> = emptyList()) = Phone(plans.toList(), slots)

    // ---- running ----

    @Test fun aSlotIsStoredBeforeItStartsAndNeverStartsTwice() {
        val p = phone(nine)
        p.onRun = { plan, slot ->
            assertEquals(now + day, plan.nextAtMs)
            assertEquals(slot, p.book.windows().single())
            assertEquals(now + day, p.plan().nextAtMs)
        }
        p.runner().fire(now); p.runner().fire(now)
        assertEquals(1, p.runs.size)
        assertEquals(Dispatched, p.state())
        assertEquals("looked at again while it runs", listOf<Long?>(now + 60_000, now + 60_000), p.alarms)
    }

    @Test fun oneThatFailsToStartIsUnclearAndTheOthersStart() {
        val p = phone(once.copy(id = "a"), once.copy(id = "b"))
        p.onRun = { plan, _ -> if (plan.id == "a") throw IOException("no") }
        p.runner().fire(now)
        assertEquals("IOException", p.book.windows().first { it.triggerId == "a" }.reason)
        assertEquals(listOf(Unknown, Dispatched), listOf(p.state("a"), p.state("b")))
        p.runner().fire(now + 60_000)
        assertEquals("an unclear run is never repeated", 2, p.runs.size)
    }

    @Test fun whatTheCallbackSaysAboutTheSlotStays() {
        for (state in listOf(Delivered, Failed, Unknown, ActionDispatched)) {
            val p = phone(hourly); p.onRun = { _, slot -> p.book.mark(slot.key, state) }
            p.runner().fire(now)
            assertEquals(state, p.state())
        }
        val failed = phone(hourly); failed.onRun = { _, slot -> failed.book.mark(slot.key, Failed, "why"); error("no") }
        failed.runner().fire(now)
        assertEquals(Failed, failed.state())
        val reminder = phone(once.copy(reminderText = "goal")); reminder.onRun = { _, slot -> reminder.book.mark(slot.key, Delivered); reminder.book.retireDeliveredOneShots() }
        reminder.runner().fire(now)
        assertNull(reminder.book.get("p")); assertNull(reminder.alarms.single())
    }

    @Test fun aCrashInTheMiddleLeavesTheNextPlansToRunLater() {
        val p = phone(once.copy(id = "a"), once.copy(id = "b"))
        p.onRun = { plan, _ -> if (plan.id == "a") throw OutOfMemoryError() }
        assertThrows(OutOfMemoryError::class.java) { p.runner().fire(now) }
        p.onRun = { _, _ -> }
        p.runner().rearm(now + 5)
        assertEquals("b is still due", now + 5, p.alarms.last())
        p.runner().fire(now + 5)
        assertEquals(listOf("a", "b"), p.runs.map { it.triggerId })
        assertEquals("a may have run", Unknown, p.state("a"))
    }

    @Test fun aBrokenPlanStopsNeitherTheOthersNorTheAlarm() {
        for (broken in listOf(daily(listOf("09:00"), "Mars/Base", now, "x"), daily(listOf("25:99"), "UTC", now, "x"))) {
            val p = phone(broken, nine)
            p.runner().fire(now)
            assertEquals("p", p.runs.single().triggerId)
            p.end(); p.runner().rearm(now)
            assertEquals("no alarm for what cannot run, so no loop", now + day, p.alarms.last())
            p.runner().rezone(now, "Mars/Base", ZoneId.of("UTC"))
            assertEquals(broken, p.plan("x"))
            assertFalse(p.runner().setEnabled("x", true, now))
            assertTrue(p.runner().setEnabled("x", false, now))
        }
    }

    @Test fun anIntervalThatMeetsARunByHandGoesOn() {
        val p = phone(hourly)
        p.book.claimNow("p", now); p.end()
        p.runner().fire(now)
        assertTrue("that was the run", p.runs.isEmpty()); assertEquals(now + 3_600_000, p.alarms.last())
        p.runner().fire(now + 3_600_000)
        assertEquals(now + 3_600_000, p.runs.single().dueAtMs)
    }

    @Test fun aRepeatingPlanWhoseNextTimeIsUsedGoesOnAndDoesNotRunTwice() {
        val ran = TriggerWindow("p", now, now, state = Delivered)
        val twoClocks = phone(daily(listOf("09:00", "20:00"), "UTC", now), slots = listOf(ran))
        twoClocks.runner().rearm(now - 300_000)
        assertEquals(ms("2026-06-08T20:00:00Z"), twoClocks.alarms.single())
        twoClocks.runner().fire(now)
        assertTrue(twoClocks.runs.isEmpty())
        val stuckForMonths = phone(hourly, slots = listOf(ran))
        stuckForMonths.runner().rearm(now + 90 * day + 1)
        assertEquals("nothing is made up", now + 90 * day + 3_600_000, stuckForMonths.plan().nextAtMs)
        val running = phone(hourly, slots = listOf(ran.copy(state = Dispatched)))
        running.runner().rearm(now)
        assertEquals("not while it runs", now, running.plan().nextAtMs)
    }

    @Test fun aUsedOneTimePlanIsShownAsOff() {
        val p = phone(once, slots = listOf(TriggerWindow("p", now, now, state = Failed)))
        p.runner().rearm(now + 5)
        assertFalse(p.plan().enabled); assertNull(p.alarms.single())
    }

    // ---- restart, waiting, alarms ----

    @Test fun afterARestartAClaimedSlotIsUnclearAndNotRepeated() {
        val p = phone(once.copy(enabled = false), slots = listOf(TriggerWindow("p", now, now)))
        p.runner().rearm(now); p.runner().fire(now)
        assertEquals(NOT_CONFIRMED, p.book.windows().single().reason)
        assertTrue(p.runs.isEmpty()); assertEquals(listOf<Long?>(null, null), p.alarms)
        assertTrue("a result found later still counts", p.end(Delivered))
    }

    @Test fun aBusyPhoneIsAskedAgainAndTheRunKeepsItsTime() {
        val p = phone(once.copy(idleOnly = true)); p.idle = false
        p.runner().fire(now)
        assertTrue(p.runs.isEmpty()); assertEquals(now + 60_000, p.alarms.single())
        p.idle = true
        p.runner().fire(now + 60_000)
        assertEquals(now, p.runs.single().dueAtMs)
    }

    @Test fun outsideItsWindowAPlanWaitsButAReminderDoesNot() {
        val p = phone(nine.copy(executionWindows = nightOnly, executionWindowZone = "UTC"), once.copy(id = "r", reminderText = "goal", executionWindows = nightOnly, executionWindowZone = "UTC"))
        p.runner().fire(now)
        assertEquals("r", p.runs.single().triggerId)
        p.end(id = "r"); p.runner().rearm(now)
        val opens = ms("2026-06-08T22:00:00Z")
        assertEquals(opens, p.alarms.last())
        p.runner().fire(opens)
        assertEquals("p" to now, p.runs.last().let { it.triggerId to it.dueAtMs })
        p.end(); assertTrue("by hand it does not wait", p.book.claimNow("p", now + 5) != null)
    }

    @Test fun anEarlyAlarmClaimsNothingAndIsSetAgain() {
        val p = phone(nine)
        p.runner().fire(now - 1)
        assertTrue(p.runs.isEmpty()); assertEquals(now, p.alarms.single())
        phone().let { it.runner().rearm(now); assertEquals(listOf<Long?>(null), it.alarms) }
    }

    /** Like the store of the host: a failed write leaves everything as it was. */
    private class FullDisk(private val book: PlanBook) : TriggerStore by book {
        override fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean) = if (book.all().any(eligible)) throw IOException("full") else emptyList<TriggerWindow>()
        override fun upsert(trigger: TriggerDefinition) = throw IOException("full")
    }

    @Test fun whenNothingCanBeSavedNothingRunsAndTheAlarmIsSetWithoutALoop() {
        val p = phone(nine, once.copy(id = "b"))
        assertThrows(IOException::class.java) { p.runner(FullDisk(p.book)).fire(now) }
        assertTrue(p.runs.isEmpty()); assertEquals(listOf<Long?>(now + 60_000), p.alarms)
        p.runner().fire(now + 60_000)
        assertEquals(2, p.runs.size)
    }

    @Test fun thePreviewIsWhenTheEngineRunsIt() {
        val some = PlanSamples(77)
        repeat(1_500) {
            val start = some.moment()
            val plan = some.plan("p", start).copy(enabled = true, idleOnly = false, reminderText = null)
            val shown = upcoming(plan, start, 1).single()
            val p = phone(plan); var at = start
            p.runner().rearm(at)
            repeat(4) { if (p.runs.isEmpty()) { at = p.alarms.last()!!; p.runner().fire(at) } }
            assertTrue("$plan at $start", p.runs.single().claimedAtMs == shown || plan.nextAtMs < start && !plan.hasWindow && at == start)
        }
    }

    // ---- on and off ----

    @Test fun turningOnMakesNothingUpButAPlanThatIsOnKeepsItsWaitingRun() {
        val off = hourly.copy(enabled = false, nextAtMs = now - 10 * 3_600_000)
        phone(off).let { it.runner().setEnabled("p", true, now); assertEquals("exactly on a due time means the next one", now + 3_600_000, it.plan().nextAtMs) }
        phone(nine.copy(enabled = false)).let { it.runner().setEnabled("p", true, now); assertEquals(now + day, it.plan().nextAtMs) }
        phone(off.copy(enabled = true)).let { assertTrue(it.runner().setEnabled("p", true, now)); assertEquals(off.nextAtMs, it.plan().nextAtMs) }
        assertFalse(phone().runner().setEnabled("p", true, now))
    }

    @Test fun aOneTimePlanThatRanStaysOffUntilItGetsANewTime() {
        for (state in listOf(Failed, Unknown, Dispatched, Delivered)) {
            val p = phone(once.copy(enabled = false), slots = listOf(TriggerWindow("p", now, now, state = state)))
            assertFalse(p.plan().canToggle(p.book.windows())); assertFalse(p.runner().setEnabled("p", true, now + 5)); assertTrue(p.alarms.isEmpty())
            p.book.upsert(p.plan().rescheduledTo(now + 9_000, p.book.windows()))
            assertTrue(p.plan().enabled)
        }
        val byHand = phone(once.copy(enabled = false, nextAtMs = now + 9_000), slots = listOf(TriggerWindow("p", now, now, state = Delivered)))
        assertTrue("a run by hand does not use it up", byHand.runner().setEnabled("p", true, now + 5))
    }

    @Test fun pausingCallsOffACheckButNotAnAction() {
        val check = hourly.copy(conditionGoal = "is it so")
        for ((state, after) in listOf(Claimed to Skipped, Dispatched to Skipped, ActionDispatched to ActionDispatched)) {
            val p = phone(check, slots = listOf(TriggerWindow("p", 5, 5, state = state)))
            p.runner().setEnabled("p", false, now)
            assertEquals(after, p.state())
            if (after == Skipped) assertEquals(CONDITION_PLAN_DISABLED, p.book.windows().single().reason)
        }
        val task = phone(hourly, slots = listOf(TriggerWindow("p", 5, 5, state = Dispatched)))
        task.runner().setEnabled("p", false, now); assertEquals(Dispatched, task.state())
    }

    @Test fun aOneTimeCheckThatWasPausedCanBeTurnedOnAgainAndChecksOnce() {
        val p = phone(once.copy(conditionGoal = "is it so"))
        p.runner().fire(now); p.runner().setEnabled("p", false, now + 5)
        assertFalse("moving a paused plan leaves it paused", p.plan().rescheduledTo(now + 9_000, p.book.windows()).enabled)
        assertTrue(p.plan().canToggle(p.book.windows())); assertTrue(p.runner().setEnabled("p", true, now + 10))
        p.runner().fire(now + 10); p.runner().fire(now + 11)
        assertEquals(2, p.runs.size); assertEquals(2, p.runs.map { it.key }.toSet().size)
    }

    // ---- another time zone ----

    private val berlin = ZoneId.of("Europe/Berlin")

    @Test fun plansFollowThePhoneAndOthersStay() {
        val at = ms("2026-06-08T14:00:00Z")
        val local = daily(listOf("09:00"), NEW_YORK, ms("2026-06-09T13:00:00Z"), "local")
        val fixed = daily(listOf("09:00"), "Asia/Kolkata", ms("2026-06-09T03:30:00Z"), "fixed")
        val paused = local.copy(id = "paused", enabled = false, executionWindows = nightOnly, executionWindowZone = NEW_YORK)
        val p = phone(local, fixed, paused, hourly.copy(id = "h", nextAtMs = at + 5), once.copy(id = "preset", nextAtMs = at + 5, executionWindows = DEEPSEEK_OFF_PEAK_WINDOWS, executionWindowZone = "UTC"))
        p.runner().rezone(at, NEW_YORK, berlin)
        assertEquals(local.copy(calendarZone = "Europe/Berlin", nextAtMs = ms("2026-06-09T07:00:00Z")), p.plan("local"))
        assertEquals(fixed, p.plan("fixed"))
        assertEquals("the window moves, the clock of a paused plan does not", paused.copy(executionWindowZone = "Europe/Berlin"), p.plan("paused"))
        p.runner().rezone(at, "UTC", berlin)
        assertEquals("UTC", p.plan("preset").executionWindowZone)
        assertEquals(2, p.alarms.size)
        p.runner().rezone(at, "Europe/Berlin", berlin)
        assertEquals("nothing at all", 2, p.alarms.size)
    }

    @Test fun aJourneyKeepsAStartThatIsWeeksAwayAndAWaitingRun() {
        val at = ms("2026-12-14T15:00:00Z")
        val p = phone(daily(listOf("09:00"), NEW_YORK, ms("2026-12-30T14:00:00Z")), daily(listOf("09:00"), NEW_YORK, at - 3_600_000, "idle").copy(idleOnly = true))
        p.idle = false
        p.runner().rezone(at, NEW_YORK, berlin)
        assertEquals(ms("2026-12-30T08:00:00Z"), p.plan().nextAtMs)
        assertEquals(at - 3_600_000, p.plan("idle").nextAtMs)
        p.runner().rezone(at, "Europe/Berlin", ZoneId.of(NEW_YORK))
        assertEquals("there and back", ms("2026-12-30T14:00:00Z"), p.plan().nextAtMs)
    }

    // ---- moving ----

    @Test fun movingReplacesTheClockThatWasDue() {
        fun moved(clocks: List<String>, zone: String, next: String, to: String, days: List<Int> = emptyList()) = daily(clocks, zone, ms(next), days = days).rescheduledTo(ms(to), emptyList()).also { assertEquals(ms(to), it.nextAtMs) }.calendarTimes
        assertEquals(listOf("08:00", "10:00"), moved(listOf("08:00", "20:00"), "UTC", "2026-06-08T20:00:00Z", "2026-06-09T10:00:00Z"))
        assertEquals("the second 01:30 is still 01:30", listOf("10:00", "20:00"), moved(listOf("01:30", "20:00"), NEW_YORK, "2026-11-01T06:30:00Z", "2026-11-01T15:00:00Z"))
        assertEquals("in a gap", listOf("10:00", "20:00"), moved(listOf("02:30", "20:00"), NEW_YORK, "2026-03-08T07:30:00Z", "2026-03-08T14:00:00Z"))
        assertEquals("with seconds", listOf("10:17"), moved(listOf("09:00"), "UTC", "2026-06-08T09:00:30Z", "2026-06-08T10:17:45Z"))
        assertEquals("no clock fits, so none is lost", listOf("08:00", "10:00", "20:00"), moved(listOf("08:00", "20:00"), "UTC", "2026-06-08T12:00:00Z", "2026-06-09T10:00:00Z"))
        assertEquals("one extra run on another weekday", listOf("10:00"), moved(listOf("09:00"), "UTC", "2026-06-12T09:00:00Z", "2026-06-10T10:00:00Z", listOf(5)))
        daily(listOf("09:00"), "Mars/Base", 5).rescheduledTo(9, emptyList()).let { assertEquals(9, it.nextAtMs) }
    }

    @Test fun movingToAUsedMomentStillRuns() {
        val p = phone(once.copy(enabled = false), slots = listOf(TriggerWindow("p", now, now, state = Failed)))
        p.book.upsert(p.plan().rescheduledTo(now, p.book.windows()))
        p.runner().fire(now + 1)
        assertEquals(now + 1, p.runs.single().dueAtMs)
    }

    @Test fun aPausedRepeatingPlanStaysPausedWhenItMoves() {
        val paused = hourly.copy(enabled = false)
        assertFalse(paused.rescheduledTo(now + 5, listOf(TriggerWindow("p", now, now, state = Delivered))).enabled)
        assertFalse(paused.copy(nextAtMs = now + 5).reopenedIfRanAndMoved(paused, listOf(TriggerWindow("p", now, now, state = Delivered))).enabled)
    }

    /** Whatever happens to them, plans go on, slots start once, and there is no alarm for something that cannot run. */
    @Test fun inLongRandomLivesNothingRunsTwiceAndNothingGetsStuck() {
        val some = PlanSamples(99)
        repeat(300) {
            var at = some.moment()
            val plans = listOf("a", "b", "c").map { some.plan(it, at) }
            val p = Phone(plans)
            val paused = plans.filter { !it.enabled }.mapTo(mutableSetOf()) { it.id }
            repeat(60) {
                val id = some.any("a", "b", "c")
                p.idle = some.chance(70)
                val fate = some.random.nextInt(4)
                p.onRun = { _, slot -> when (fate) { 0 -> error("no"); 1 -> { p.book.mark(slot.key, Delivered); p.book.retireDeliveredOneShots() } } }
                when (some.random.nextInt(9)) {
                    0, 1, 2 -> p.runner().fire(at)
                    3 -> {
                        val on = some.chance(60); val ran = p.book.get(id)?.endedByRunning(p.book.windows()) == true
                        if (p.runner().setEnabled(id, on, at)) if (on) paused -= id else if (!ran) paused += id
                    }
                    4 -> { p.runner().rezone(at, some.any(PLACES), ZoneId.of(some.any(PLACES))) }
                    5 -> { p.book.undoFutureRuns(at); p.runner().rearm(at) }
                    6 -> p.book.claimNow(id, at)?.let { if (!p.book.get(id)!!.repeats && it.dueAtMs == p.book.get(id)!!.nextAtMs) paused -= id; p.runs += it; p.book.mark(it.key, Dispatched); p.runner().rearm(at) }
                    7 -> p.book.get(id)?.let { p.book.upsert(it.rescheduledTo(at + 5_000, p.book.windows())); p.runner().rearm(at) }
                    8 -> p.book.windows().filter { it.state.isActive }.forEach { p.book.mark(it.key, some.any(Delivered, Failed)); p.runner().rearm(at) }
                }
                p.book.all().forEach { plan ->
                    if (plan.id in paused) assertFalse("a paused plan is on: $plan", plan.enabled)
                    val slots = p.book.windows()
                    if (plan.enabled && !slots.activeIn(plan.id)) assertFalse("stuck: $plan $slots", plan.slotTaken(slots) && p.alarms.isNotEmpty())
                    if (plan.repeats && plan.enabled) assertTrue("no alarm: $plan", p.alarms.isEmpty() || p.alarms.last() != null)
                }
                at += some.any(0L, 1_000L, 3_600_000L, 86_400_000L, -200_000L)
            }
            val kept = p.runs.groupBy { it.key }.filterValues { it.size > 1 }
            // Only a clock that was far ahead makes the ledger forget a run, and here it never is.
            assertTrue("$kept", kept.isEmpty())
        }
    }
}
