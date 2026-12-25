package com.shlok.ezer.task.ui

import com.shlok.ezer.core.trigger.MemoryTriggerStore
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import com.shlok.ezer.core.trigger.canToggle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanSectionTest {
    private fun oneShot(enabled: Boolean = true, nextAtMs: Long = 1_000L) =
        TriggerDefinition(id = "once", threadId = "thread", goal = "remind me", nextAtMs = nextAtMs, enabled = enabled)

    private fun window(state: TriggerWindowState, dueAtMs: Long) =
        TriggerWindow(triggerId = "once", dueAtMs = dueAtMs, claimedAtMs = dueAtMs, state = state)

    private fun claimedOneShot(due: Long, state: TriggerWindowState): TriggerSnapshot {
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(oneShot(nextAtMs = due)), emptyList()))
        val claimed = store.claimDue(due).single()
        store.mark(claimed.key, state)
        return store.snapshot()
    }

    @Test fun dispatchedOneShotIsRunningNotCompleted() {
        val due = 1_000L
        val snapshot = claimedOneShot(due, TriggerWindowState.Dispatched)
        val plan = snapshot.triggers.single()
        val last = latestPlanWindow(snapshot.windows, plan.id)

        assertFalse("after claiming, the one-time plan was turned off by the scheduler", plan.enabled)
        assertEquals(TriggerWindowState.Dispatched, last?.state)
        assertEquals(PlanSection.Running, planSection(plan, snapshot.windows, due + 1))
        assertNotEquals(PlanSection.Completed, planSection(plan, snapshot.windows, due + 1))
        assertEquals(PlanRowStatus.RunningNow, planRowStatus(plan, last))
    }

    @Test fun claimedAndActionDispatchedOneShotsAreRunningToo() {
        val due = 1_000L
        for (state in listOf(TriggerWindowState.Claimed, TriggerWindowState.ActionDispatched)) {
            val snapshot = claimedOneShot(due, state)
            val plan = snapshot.triggers.single()
            assertEquals(state.name, PlanSection.Running, planSection(plan, snapshot.windows, due + 1))
            assertEquals(state.name, PlanRowStatus.RunningNow, planRowStatus(plan, snapshot.windows.single()))
        }
    }

    @Test fun pausedPlansStayStopped() {
        val pausedOnce = oneShot(enabled = false, nextAtMs = 5_000L)
        assertEquals(PlanSection.Stopped, planSection(pausedOnce, emptyList(), 1_000L))
        assertEquals(PlanRowStatus.Paused, planRowStatus(pausedOnce, null))

        val pausedInterval = pausedOnce.copy(id = "interval", intervalMs = 60_000L)
        assertEquals(PlanSection.Stopped, planSection(pausedInterval, emptyList(), 5_000L))
        assertEquals(PlanSection.Stopped, planSection(pausedInterval, emptyList(), 9_999L))
        assertEquals(PlanRowStatus.Paused, planRowStatus(pausedInterval, null))

        val pausedCalendar = pausedOnce.copy(
            id = "calendar", calendarTime = "08:00", calendarZone = "Asia/Shanghai",
            calendarDays = listOf(1, 2, 3, 4, 5, 6, 7),
        )
        assertEquals(PlanSection.Stopped, planSection(pausedCalendar, emptyList(), 9_999L))
        assertEquals(PlanRowStatus.Paused, planRowStatus(pausedCalendar, null))
    }

    @Test fun finishedOneShotStaysCompleted() {
        val due = 1_000L
        val plan = oneShot(enabled = false, nextAtMs = due)
        val expected = mapOf(
            TriggerWindowState.Delivered to PlanRowStatus.Done,
            TriggerWindowState.Failed to PlanRowStatus.Failed,
            TriggerWindowState.Skipped to PlanRowStatus.Checked,
        )
        for ((state, status) in expected) {
            val w = window(state, due)
            assertEquals(state.name, PlanSection.Completed, planSection(plan, listOf(w), due + 1))
            assertEquals(state.name, status, planRowStatus(plan, w))
        }
    }

    @Test fun latestWindowPicksTheInFlightOneAfterAManualRun() {
        val due = 8_000L
        val manualAt = 8_300L
        val scheduledAt = 9_000L
        val plan = oneShot(nextAtMs = due)
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), emptyList()))
        val manual = store.claimNow(plan.id, manualAt)!!
        store.mark(manual.key, TriggerWindowState.Delivered)
        val scheduled = store.claimDue(scheduledAt).single()
        store.mark(scheduled.key, TriggerWindowState.Dispatched)
        val snapshot = store.snapshot()
        val claimed = snapshot.triggers.single()

        assertFalse(claimed.enabled)
        assertEquals(2, snapshot.windows.size)
        val latest = latestPlanWindow(snapshot.windows, claimed.id)
        assertEquals(TriggerWindowState.Dispatched, latest?.state)
        assertEquals(due, latest?.dueAtMs)
        assertEquals(PlanSection.Running, planSection(claimed, snapshot.windows, scheduledAt + 1))
        assertEquals(PlanRowStatus.RunningNow, planRowStatus(claimed, latest))
        assertTrue(PlanRunsInFlight().check(snapshot, scheduledAt))
    }

    @Test fun latestWindowWithoutInFlightUsesClaimedTimeFirst() {
        val older = TriggerWindow("once", dueAtMs = 100L, claimedAtMs = 100L, state = TriggerWindowState.Delivered)
        val newer = TriggerWindow("once", dueAtMs = 90L, claimedAtMs = 200L, state = TriggerWindowState.Failed)
        assertEquals(newer, latestPlanWindow(listOf(older, newer), "once"))
    }

    @Test fun newerSettledWindowWinsOverAnOlderUnfinishedOne() {
        val stale = TriggerWindow("once", dueAtMs = 1_000L, claimedAtMs = 1_000L, state = TriggerWindowState.Claimed)
        val newer = TriggerWindow("once", dueAtMs = 2_000L, claimedAtMs = 2_000L, state = TriggerWindowState.Failed)
        val snapshot = TriggerSnapshot(listOf(oneShot(enabled = false, nextAtMs = 1_000L)), listOf(stale, newer))
        val plan = snapshot.triggers.single()
        val latest = latestPlanWindow(snapshot.windows, plan.id)
        assertEquals(newer, latest)
        assertEquals(PlanSection.Completed, planSection(plan, snapshot.windows, 3_000L))
        assertEquals(PlanRowStatus.Failed, planRowStatus(plan, latest))
        assertFalse(PlanRunsInFlight().check(snapshot, 3_000L))
    }

    @Test fun expiredOneShotCannotBeToggledBackOn() {
        val due = 8_000L
        val plan = oneShot(enabled = false, nextAtMs = due)
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), emptyList()))
        val runNow = store.claimNow(plan.id, 9_000L)!!
        val snapshot = store.snapshot()
        val expired = snapshot.triggers.single()

        assertEquals(TriggerWindowState.Claimed, runNow.state)
        assertEquals(PlanSection.Running, planSection(expired, snapshot.windows, 10_000L))
        assertTrue(expired.canToggle(snapshot.windows))
        assertFalse(canTogglePlan(expired, snapshot.windows, 10_000L))
        assertFalse(canTogglePlan(expired, emptyList(), 10_000L))
    }

    @Test fun recurringAndNotYetDuePlansKeepTheirToggle() {
        val interval = oneShot(enabled = false, nextAtMs = 5_000L).copy(id = "interval", intervalMs = 60_000L)
        assertTrue(canTogglePlan(interval, emptyList(), 9_999L))

        val notDue = oneShot(enabled = false, nextAtMs = 5_000L)
        assertTrue(canTogglePlan(notDue, emptyList(), 1_000L))
    }

    @Test fun anotherPlansInFlightWindowDoesNotAffectClassification() {
        val other = oneShot(enabled = false, nextAtMs = 5_000L).copy(id = "other")
        val otherInFlight = TriggerWindow("a", dueAtMs = 1_000L, claimedAtMs = 1_000L, state = TriggerWindowState.Dispatched)
        assertEquals(PlanSection.Stopped, planSection(other, listOf(otherInFlight), 2_000L))
        assertNull(latestPlanWindow(listOf(otherInFlight), other.id))
        assertEquals(PlanRowStatus.Paused, planRowStatus(other, null))
    }

    @Test fun aPlanWhoseZoneOrClockCannotBeReadSaysWhatToCorrectAndCannotBeSwitchedOn() {
        val fine = oneShot(enabled = false).copy(calendarTime = "09:00", calendarZone = "UTC")
        assertNull(planProblem(fine))
        assertTrue(canTogglePlan(fine, emptyList(), 2_000))
        assertEquals("Enter a valid time zone ID", planProblem(fine.copy(calendarZone = "Mars/Base")))
        val clock = fine.copy(calendarTime = "25:99")
        assertEquals("Enter valid HH:mm times, separated by commas", planProblem(clock))
        assertFalse(canTogglePlan(clock, emptyList(), 2_000))
        assertFalse(PlanRunsInFlight().check(TriggerSnapshot(listOf(clock.copy(enabled = true)), emptyList()), 2_000))
    }
}
