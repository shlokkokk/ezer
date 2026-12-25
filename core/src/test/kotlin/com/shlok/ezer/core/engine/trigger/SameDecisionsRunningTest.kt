package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.PlanValidation
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerStore
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decisions for the old part, asked of the new one. One damaged plan, a used slot or a new time zone never silences a plan. */
class SameDecisionsRunningTest {
    private val now = at("2026-12-14T08:00:00Z")
    private val armed = mutableListOf<Long?>()
    private val sent = mutableListOf<String>()

    private fun at(text: String) = Instant.parse(text).toEpochMilli()
    private fun daily(id: String, next: Long, clock: String = "09:00", zone: String = "UTC") =
        TriggerDefinition(id, "t", "do", next, calendarTime = clock, calendarZone = zone)
    private fun store(vararg plans: TriggerDefinition) = PlanBook(TriggerSnapshot(plans.toList(), emptyList()))
    private fun engine(store: TriggerStore) = PlanRunner(store, { armed += it }) { _, w ->
        sent += w.key
        store.mark(w.key, TriggerWindowState.Delivered)
    }

    @Test fun aPlanWithAnUnknownZoneOrClockStopsNoOtherPlan() {
        for (bad in listOf(daily("bad", now, zone = "Mars/Base"), daily("bad", now, clock = "25:99"))) {
            armed.clear(); sent.clear()
            val store = store(bad, daily("good", now))
            engine(store).fire(now)
            assertEquals(listOf("good:$now"), sent)
            assertEquals("no alarm loop for the damaged one", listOf<Long?>(at("2026-12-14T09:00:00Z")), armed)
            assertEquals(bad, store.get("bad"))
            assertTrue(store.windows().none { it.triggerId == "bad" })
        }
    }

    @Test fun aDamagedPlanStopsNoZoneChangeOrClockRepair() {
        val far = now + 400 * 86_400_000L
        val bad = daily("bad", now, clock = "25:99")
        val store = PlanBook(TriggerSnapshot(listOf(bad, daily("good", far + 1)), listOf(
            TriggerWindow("bad", far, far, state = TriggerWindowState.Delivered), TriggerWindow("good", far, far, state = TriggerWindowState.Delivered))))
        assertTrue(store.undoFutureRuns(now))
        assertEquals(at("2026-12-14T09:00:00Z"), store.get("good")!!.nextAtMs)
        engine(store).rezone(now, "UTC", ZoneId.of("Asia/Kolkata"))
        assertEquals("Asia/Kolkata", store.get("good")!!.calendarZone)
        assertEquals(bad, store.get("bad"))
    }

    @Test fun aDamagedPlanCanBeShownAndRepairedInTheEditorButNotSwitchedOn() {
        val bad = daily("bad", now, zone = "Mars/Base").copy(enabled = false)
        assertTrue(upcoming(bad, now, 3).isEmpty())
        assertFalse(bad.canToggle(emptyList()))
        assertFalse(engine(store(bad)).setEnabled("bad", true, now))
        val draft = bad.toPlanDraft()
        assertEquals("Mars/Base", draft.zone)
        val error = runCatching { editedTrigger(draft, bad, "x", "x", now) }.exceptionOrNull() as PlanValidationException
        assertEquals(PlanValidation.InvalidZone, error.reason)
        val repaired = editedTrigger(draft.copy(zone = "UTC"), bad, "x", "x", now)
        assertEquals(at("2026-12-14T09:00:00Z"), repaired.nextAtMs)
    }

    @Test fun aRunNowAtTheExactPlannedTimeDoesNotStopTheInterval() {
        val store = store(TriggerDefinition("every", "t", "do", 2_000, intervalMs = 60_000))
        val manual = store.claimNow("every", 2_000)!!
        store.mark(manual.key, TriggerWindowState.Delivered)
        engine(store).rearm(2_500)
        assertEquals(listOf<Long?>(62_000), armed)
        engine(store).fire(2_500)
        assertTrue("the slot of the manual run is used", sent.isEmpty())
        engine(store).fire(62_000)
        assertEquals(listOf("every:62000"), sent)
    }

    @Test fun aClockAddedAfterASmallCorrectionDoesNotStopTheDailyPlan() {
        val nine = at("2026-12-14T09:00:00Z")
        val back = at("2026-12-14T08:55:00Z")
        val store = store(daily("daily", nine))
        engine(store).fire(nine)
        val current = store.get("daily")!!
        val edited = editedTrigger(current.toPlanDraft().copy(clock = "09:00, 20:00"), current, "x", "x", back)
        assertEquals(nine, edited.nextAtMs)
        assertTrue(store.edit(edited, current))
        engine(store).rearm(back)
        assertEquals(at("2026-12-14T20:00:00Z"), armed.last())
        engine(store).fire(nine)
        assertEquals(listOf("daily:$nine"), sent)
        engine(store).fire(at("2026-12-14T20:00:00Z"))
        assertEquals(2, sent.size)
    }

    @Test fun aStuckPlanWaitsForItsNextTimeInsteadOfRunningAtOnceAndAPausedOneCanBeSwitchedOn() {
        val used = TriggerWindow("p", 2_000, 2_000, state = TriggerWindowState.Unknown)
        for (enabled in listOf(true, false)) {
            armed.clear()
            val store = PlanBook(TriggerSnapshot(listOf(
                TriggerDefinition("p", "t", "do", 2_000, intervalMs = 60_000, enabled = enabled)), listOf(used)))
            assertTrue(engine(store).setEnabled("p", true, 200_000))
            assertEquals(listOf<Long?>(242_000), armed)
            engine(store).fire(200_000)
            assertTrue("an uncertain run is not repeated", sent.isEmpty())
        }
    }

    @Test fun aRunThatIsStillGoingKeepsItsSlot() {
        val store = store(TriggerDefinition("every", "t", "do", 2_000, intervalMs = 60_000))
        store.mark(store.claimNow("every", 2_000)!!.key, TriggerWindowState.Dispatched)
        engine(store).rearm(2_500)
        assertEquals(2_000L, store.get("every")!!.nextAtMs)
        assertEquals(listOf<Long?>(62_500), armed)
    }

    @Test fun aNewZoneKeepsADelayedStart() {
        val store = store(
            daily("later", at("2026-12-30T09:00:00Z")),
            daily("moved", at("2026-12-20T10:00:30Z"), clock = "10:00").copy(calendarDays = listOf(1)),
            daily("usual", at("2026-12-14T09:00:00Z")),
        )
        engine(store).rezone(now, "UTC", ZoneId.of("America/New_York"))
        assertEquals(at("2026-12-30T14:00:00Z"), store.get("later")!!.nextAtMs)
        assertEquals("a single run on another weekday stays", at("2026-12-20T15:00:30Z"), store.get("moved")!!.nextAtMs)
        assertEquals(at("2026-12-14T14:00:00Z"), store.get("usual")!!.nextAtMs)
        assertEquals(at("2026-12-14T14:00:00Z"), armed.single())
    }

    @Test fun aNewZoneKeepsARunThatWaitsForItsWindow() {
        val due = at("2026-12-14T07:00:00Z")
        val store = store(daily("wait", due, clock = "07:00").copy(
            executionWindowZone = "Asia/Tokyo", executionWindows = listOf(ExecutionWindow(18 * 60, 19 * 60))))
        engine(store).rezone(now, "UTC", ZoneId.of("America/New_York"))
        assertEquals("America/New_York", store.get("wait")!!.calendarZone)
        assertEquals(due, store.get("wait")!!.nextAtMs)
        engine(store).fire(at("2026-12-14T09:00:00Z"))
        engine(store).fire(at("2026-12-14T09:00:01Z"))
        assertEquals(listOf("wait:$due"), sent)
        assertEquals(at("2026-12-14T12:00:00Z"), store.get("wait")!!.nextAtMs)
    }

    @Test fun aWeeklyWindowThatFallsIntoTheClockChangeOpensAWeekLater() {
        val sunday = listOf(ExecutionWindow(150, 180, listOf(7)))
        assertEquals(at("2026-03-15T06:30:00Z"), nextExecutionWindowAt(sunday, "America/New_York", at("2026-03-02T12:00:00Z")))
        assertEquals(at("2026-03-15T06:30:00Z"), nextExecutionWindowAt(sunday, "America/New_York", at("2026-03-01T08:00:00Z")))
    }

    @Test fun aNewOrCopiedPlanInTheHourBeforeTheRepeatedHourCanBeSaved() {
        val zone = ZoneId.of("America/New_York")
        val before = at("2026-11-01T05:30:00Z")
        val draft = newPlanDraft(before, zone).copy(content = "do")
        assertEquals(at("2026-11-01T06:30:00Z"), editedTrigger(draft, null, "n", "t", before + 60_000).nextAtMs)
        val old = TriggerDefinition("old", "t", "do", 1_000, executionWindowZone = zone.id, executionWindows = listOf(ExecutionWindow(0, 1440)))
        assertEquals(at("2026-11-01T06:30:00Z"), editedTrigger(old.toCopyPlanDraft(before), null, "n", "t", before + 60_000).nextAtMs)
    }
}
