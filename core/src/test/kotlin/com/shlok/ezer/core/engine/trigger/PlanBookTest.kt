package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.trigger.CONDITION_PLAN_EDITED
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import com.shlok.ezer.core.trigger.TriggerWindowState.ActionDispatched
import com.shlok.ezer.core.trigger.TriggerWindowState.Claimed
import com.shlok.ezer.core.trigger.TriggerWindowState.Delivered
import com.shlok.ezer.core.trigger.TriggerWindowState.Dispatched
import com.shlok.ezer.core.trigger.TriggerWindowState.Failed
import com.shlok.ezer.core.trigger.TriggerWindowState.Skipped
import com.shlok.ezer.core.trigger.TriggerWindowState.Unknown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanBookTest {
    private val now = ms("2026-06-08T09:00:00Z")
    private val once = TriggerDefinition("p", "chat", "goal", now)
    private val hourly = once.copy(intervalMs = 3_600_000)

    private fun book(vararg plans: TriggerDefinition, slots: List<TriggerWindow> = emptyList()) = PlanBook(TriggerSnapshot(plans.toList(), slots))

    @Test fun claimingWritesTheSlotAndTheNextTimeAtOnce() {
        val book = book(once.copy(nextAtMs = 1_000, intervalMs = 1_000))
        val slot = book.claimDue(4_100).single()
        assertEquals(TriggerWindow("p", 1_000, 4_100, 3), slot)
        assertEquals(5_000, book.get("p")!!.nextAtMs)
        assertEquals(listOf(slot), book.windows())
        assertTrue("twice for one time is one run", book.claimDue(4_100).isEmpty())
    }

    @Test fun manyMissedTimesAreOneRunAndNoneOverlaps() {
        val book = book(daily(listOf("09:00"), "UTC", now - 7 * 86_400_000))
        val slot = book.claimDue(now + 5).single()
        assertEquals(now + 86_400_000, book.get("p")!!.nextAtMs)
        assertTrue("the first run still goes on", book.claimDue(now + 86_400_000).isEmpty())
        book.mark(slot.key, Failed)
        assertEquals(now + 86_400_000, book.claimDue(now + 86_400_000).single().dueAtMs)
    }

    @Test fun plansAreClaimedInTheirOrderAndOnlyWhenEligible() {
        val book = book(once.copy(id = "b"), once.copy(id = "a", nextAtMs = 5), once.copy(id = "off", enabled = false), once.copy(id = "later", nextAtMs = now + 1))
        assertEquals(listOf("b", "a"), book.claimDue(now).map { it.triggerId })
        assertTrue(book(once).claimDue(now) { false }.isEmpty())
    }

    @Test fun aPlanThatCannotBeReadIsLeftAloneAndTheOthersRun() {
        val broken = daily(listOf("09:00"), "Mars/Base", now, "broken")
        val book = book(broken, once)
        assertEquals("p", book.claimDue(now).single().triggerId)
        assertEquals(broken, book.get("broken"))
    }

    @Test fun aRunByHandLeavesTheNextTimeAloneAndIsOneAtATime() {
        val book = book(hourly.copy(nextAtMs = now + 5))
        val byHand = book.claimNow("p", now)!!
        assertEquals(now, byHand.dueAtMs)
        assertNull("one at a time", book.claimNow("p", now))
        book.mark(byHand.key, Delivered)
        assertEquals("the plan goes on", now + 5, book.claimDue(now + 5).single().dueAtMs)
        assertNull(book.claimNow("gone", now))
    }

    @Test fun runsByHandInOneMillisecondDifferAndWorkForAPausedPlan() {
        val paused = once.copy(nextAtMs = now + 50, enabled = false)
        val book = book(paused)
        val keys = List(3) { book.claimNow("p", now)!!.key.also { book.mark(it, Delivered) } }
        assertEquals(3, keys.toSet().size)
        assertEquals(paused, book.get("p"))
        book.retireDeliveredOneShots()
        assertNotNull("its real time is still to come", book.get("p"))
    }

    @Test fun aFinalStateStaysAndAnUnclearOneCanStillBeSettled() {
        for (from in TriggerWindowState.entries) for (to in TriggerWindowState.entries) {
            val book = book(once, slots = listOf(TriggerWindow("p", 1, 1, state = from, reason = "before")))
            val changes = from !in setOf(Delivered, Skipped, Failed)
            assertEquals("$from to $to", changes, book.mark("p:1", to))
            assertEquals(TriggerWindow("p", 1, 1, state = if (changes) to else from, reason = "before".takeIf { !changes }), book.windows().single())
        }
        assertFalse(book(once).mark("p:1", Failed))
    }

    @Test fun oneHundredOldRunsAreKeptButNeverAtTheCostOfAUsedOrRunningOne() {
        val old = TriggerWindow("p", now - 500_000, 5, state = Failed)
        val active = TriggerWindow("p", now - 400_000, 5, state = Dispatched)
        val book = book(once.copy(enabled = false, nextAtMs = old.dueAtMs), slots = listOf(old, active) + (1..100).map { TriggerWindow("p", now - 1_000 + it, 5, state = Failed) } +
            TriggerWindow("p", now + 5, 5, state = Claimed))
        book.mark("p:${now + 5}", Delivered)
        assertEquals(102, book.windows().size)
        assertTrue(book.windows().containsAll(listOf(old, active)))
        assertFalse("a one-time plan cannot run again", book.get("p")!!.canToggle(book.windows()))
    }

    @Test fun onlyADeliveredOneTimePlanIsRetired() {
        for (state in TriggerWindowState.entries) {
            val book = book(once.copy(enabled = false), hourly.copy(id = "h"), slots = listOf(TriggerWindow("p", now, now, state = state), TriggerWindow("h", now, now, state = state)))
            book.retireDeliveredOneShots()
            assertEquals("$state", state != Delivered, book.get("p") != null)
            assertEquals(if (state == Delivered) 1 else 2, book.windows().size)
            assertNotNull(book.get("h"))
        }
    }

    @Test fun returnedListsAreCopiesAndRemovingTakesTheRunsAlong() {
        val book = book(once, slots = listOf(TriggerWindow("p", 1, 1), TriggerWindow("q", 1, 1)))
        val plans = book.all(); val slots = book.windows()
        book.remove("p"); book.remove("nobody")
        assertEquals(1, plans.size); assertEquals(2, slots.size)
        assertEquals(TriggerSnapshot(emptyList(), listOf(TriggerWindow("q", 1, 1))), book.snapshot())
    }

    @Test fun theMessageAPlanWasMadeFromIsForgottenButNotTheGroup() {
        val peer = ChannelPeer("c", "someone", "t", "group", "message-1")
        val book = book()
        book.upsert(once.copy(channelPeer = peer))
        assertEquals(peer.copy(replyReference = null), book.get("p")!!.channelPeer)
        book.edit(once.copy(channelPeer = peer))
        assertEquals(peer.copy(replyReference = null), book.get("p")!!.channelPeer)
    }

    @Test fun permissionWithoutPeopleOrForAReminderIsNone() {
        val book = book()
        book.upsert(once.copy(sendsAllowed = true)); assertFalse(book.get("p")!!.sendsAllowed)
        book.upsert(once.copy(sendsAllowed = true, people = listOf(ANA), reminderText = "goal")); assertFalse(book.get("p")!!.sendsAllowed)
        book.upsert(once.copy(sendsAllowed = true, people = listOf(ANA))); assertTrue(book.get("p")!!.sendsAllowed)
    }

    // ---- the clock was wrong ----

    @Test fun plansComeBackAfterTheClockWasFarAhead() {
        val ahead = now + 400 * 86_400_000L
        val ran = TriggerWindow("p", ahead, ahead, state = Delivered)
        val day = daily(listOf("09:00"), "UTC", ahead + 86_400_000).copy(lastFiredAtMs = ahead, baselineAtMs = ahead)
        val book = book(day, hourly.copy(id = "h", nextAtMs = ahead + 5), once.copy(id = "one", enabled = false, nextAtMs = ahead), hourly.copy(id = "later", nextAtMs = ahead),
            slots = listOf(ran, ran.copy(triggerId = "h"), ran.copy(triggerId = "one")))
        assertTrue(book.undoFutureRuns(now))
        assertEquals(day.copy(nextAtMs = now + 86_400_000, lastFiredAtMs = now, baselineAtMs = now), book.get("p"))
        assertEquals(now + 3_600_000, book.get("h")!!.nextAtMs)
        assertFalse(book.get("one")!!.enabled)
        assertEquals("never ran, so it keeps its time", ahead, book.get("later")!!.nextAtMs)
        assertEquals(listOf("one"), book.windows().map { it.triggerId })
        assertFalse("nothing is left to do", book.undoFutureRuns(now))
    }

    @Test fun aSmallCorrectionOrARunningPlanIsLeftAlone() {
        val tenMinutes = 600_000L
        fun undone(ahead: Long, state: TriggerWindowState = Delivered) = book(hourly.copy(enabled = false), slots = listOf(TriggerWindow("p", now, now + ahead, state = state))).undoFutureRuns(now)
        assertFalse(undone(tenMinutes - 1_000)); assertFalse(undone(tenMinutes)); assertTrue(undone(tenMinutes + 1))
        listOf(Claimed, Dispatched, ActionDispatched).forEach { assertFalse(undone(tenMinutes * 2, it)) }
        assertTrue(undone(tenMinutes * 2, Unknown))
    }

    @Test fun aRepairNeverTurnsAPausedPlanOnAndSurvivesABrokenOne() {
        val slot = TriggerWindow("p", now + 9_000_000, now + 9_000_000, state = Delivered)
        val book = book(daily(listOf("09:00"), "Mars/Base", now, "broken"), hourly.copy(enabled = false, nextAtMs = now + 9_900_000), slots = listOf(slot.copy(triggerId = "broken"), slot))
        assertTrue(book.undoFutureRuns(now))
        assertEquals(hourly.copy(enabled = false, nextAtMs = now + 3_600_000), book.get("p"))
    }

    @Test fun peopleGoThroughEverythingUnchanged() {
        val people = listOf(ANA, OTHER_ANA, ODD_NAME)
        val plan = daily(listOf("09:00"), NEW_YORK, now).copy(people = people, openPeople = listOf("leo"), sendsAllowed = true, preauthorizedCallNumber = "+919555511111",
            channelPeer = ChannelPeer("c", "someone", "t", "group"), miniappId = "app", miniappFeed = "feed")
        val book = book(plan, daily(listOf("09:00"), NEW_YORK, now, "other"))
        fun same(step: String) {
            val p = book.get("p")!!
            assertEquals(step, plan, p.copy(nextAtMs = plan.nextAtMs, enabled = true, calendarTime = plan.calendarTime, calendarTimes = emptyList(), calendarZone = plan.calendarZone, goal = plan.goal))
            assertTrue(step, book.get("other")!!.people.isEmpty())
        }
        val runner = PlanRunner(book, {}) { p, _ -> if (p.id == "p") assertEquals(people, p.people) }
        runner.fire(now); same("run")
        book.mark(book.windows().first().key, Delivered); same("end")
        runner.setEnabled("p", false, now); same("pause"); runner.setEnabled("p", true, now); same("on")
        runner.rezone(now, NEW_YORK, java.time.ZoneId.of("Europe/Berlin")); same("journey")
        book.upsert(book.get("p")!!.rescheduledTo(now + 5_000_000, book.windows())); same("move")
        book.claimNow("p", now + 5)!!.let { book.mark(it.key, Delivered) }; same("by hand")
        book.undoFutureRuns(now - 90_000_000); same("repair")
        val before = book.get("p")!!
        book.edit(editedTrigger(before.toPlanDraft(), before, "", "", now), before); same("edit")
        val read = readSavedPlans(writeSavedPlans(book.snapshot()))!!
        assertEquals(book.snapshot(), read.snapshot)
    }

    @Test fun manyThreadsClaimOneSlotOnce() {
        repeat(50) {
            val book = book(hourly)
            val claimed = java.util.concurrent.atomic.AtomicInteger()
            List(4) { Thread { claimed.addAndGet(book.claimDue(now).size) }.apply { start() } }.forEach { it.join() }
            assertEquals(1, claimed.get())
        }
    }

    @Test fun anEditCallsOffTheCheckButNotTheAction() {
        val checks = hourly.copy(conditionGoal = "is it so")
        for (state in listOf(Claimed, Dispatched, ActionDispatched)) {
            val book = book(checks, slots = listOf(TriggerWindow("p", 5, 5, state = state)))
            assertTrue(book.edit(checks.copy(goal = "another"), checks))
            val slot = book.windows().single()
            assertEquals(if (state == ActionDispatched) state to null else Skipped to CONDITION_PLAN_EDITED, slot.state to slot.reason)
        }
        val plain = book(hourly, slots = listOf(TriggerWindow("p", 5, 5, state = Dispatched)))
        plain.edit(hourly.copy(goal = "another"), hourly)
        assertEquals("without a condition the run goes on", Dispatched, plain.windows().single().state)
        assertFalse("the plan is gone", book().edit(hourly))
    }
}
