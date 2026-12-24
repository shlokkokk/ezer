package com.shlok.ezer.core.trigger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerToggleTest {
    private val now = 1_000_000L

    private fun plan(enabled: Boolean = false) =
        TriggerDefinition("plan", "thread", "goal", now + 60_000, enabled = enabled)

    private fun window(dueAtMs: Long, state: TriggerWindowState = TriggerWindowState.Delivered) =
        TriggerWindow("plan", dueAtMs, dueAtMs, state = state)

    private fun engine(plan: TriggerDefinition, window: TriggerWindow?): TriggerEngine {
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), listOfNotNull(window)))
        return TriggerEngine(store, {}, dispatch = { _, _ -> })
    }

    
    @Test fun manualRunDoesNotBlockResumingAOneShot() {
        val plan = plan()
        val manual = window(now)

        assertTrue(plan.canToggle(listOf(manual)))
        assertTrue(engine(plan, manual).setEnabled(plan.id, true, now))
    }

    
    @Test fun aOneShotThatUsedItsOwnSlotCannotBeResumed() {
        val plan = plan()
        val used = window(plan.nextAtMs)

        assertFalse(plan.canToggle(listOf(used)))
        assertFalse(engine(plan, used).setEnabled(plan.id, true, now))
    }

    @Test fun enabledPlansCanAlwaysBePaused() {
        val plan = plan(enabled = true)
        assertTrue(plan.canToggle(listOf(window(plan.nextAtMs))))
    }

    
    @Test fun pausingAConditionPlanSkipsItsInFlightWindow() {
        val plan = plan(enabled = true).copy(conditionGoal = "price above 100")
        val checking = window(plan.nextAtMs, TriggerWindowState.Dispatched)
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), listOf(checking)))

        assertTrue(TriggerEngine(store, {}, dispatch = { _, _ -> }).setEnabled(plan.id, false, now))

        val skipped = store.windows().single { it.key == checking.key }
        assertEquals(TriggerWindowState.Skipped, skipped.state)
        assertEquals(CONDITION_PLAN_DISABLED, skipped.reason)
        assertTrue(store.windows().none { it.state == TriggerWindowState.Dispatched })
        assertFalse(store.get(plan.id)!!.enabled)
    }

    @Test fun repeatingPlansStayToggleable() {
        val plan = plan().copy(intervalMs = 60_000)

        assertTrue(plan.canToggle(emptyList()))
        assertTrue(engine(plan, null).setEnabled(plan.id, true, now))
    }

    private fun switchedOn(plan: TriggerDefinition, at: Long): TriggerDefinition {
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), emptyList()))
        val engine = TriggerEngine(store, {}, dispatch = { _, _ -> })
        assertTrue(engine.setEnabled(plan.id, true, at))
        return store.get(plan.id)!!
    }

    @Test fun aRepeatingPlanSwitchedOnLaterWaitsForItsNextTime() {
        val plan = plan().copy(intervalMs = 60_000)
        assertEquals(now + 60_000, switchedOn(plan, now).nextAtMs)
        assertEquals(now + 240_000, switchedOn(plan, now + 200_000).nextAtMs)
        assertEquals("exactly on time is the next one", now + 240_000, switchedOn(plan, now + 180_000).nextAtMs)
    }

    @Test fun aDailyPlanSwitchedOnLaterWaitsForItsNextTime() {
        val eight = nextCalendarAt("08:00", "Asia/Kolkata", emptyList(), now)
        val plan = plan().copy(nextAtMs = eight, calendarTime = "08:00", calendarZone = "Asia/Kolkata")
        val day = 24 * 3_600_000L
        assertEquals(eight + 5 * day, switchedOn(plan, eight + 4 * day + 1).nextAtMs)
    }

    @Test fun aPlanThatIsOnAlreadyKeepsAnOverdueTime() {
        val plan = plan(enabled = true).copy(intervalMs = 60_000)
        assertEquals(plan.nextAtMs, switchedOn(plan, now + 200_000).nextAtMs)
    }
}
