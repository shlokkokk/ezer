package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.trigger.PlanValidation
import com.shlok.ezer.core.trigger.PlanValidation.*
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSource
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanFormTest {
    private val now = ms("2026-06-08T09:00:00Z")
    private val fine = PlanDraft(content = "goal", firstAt = "2026-06-08 10:00", zone = "UTC")
    private val once = TriggerDefinition("p", "chat", "goal", now + 60_000)
    private fun save(draft: PlanDraft, original: TriggerDefinition? = null, at: Long = now) = editedTrigger(draft, original, "new", "thread", at)
    private fun refused(reason: PlanValidation, draft: PlanDraft, original: TriggerDefinition? = null, at: Long = now) =
        assertEquals(reason, assertThrows("$draft", PlanValidationException::class.java) { save(draft, original, at) }.reason)
    private val local get() = ZoneId.systemDefault().id

    @Test fun everyLimitIsExact() {
        fun x(n: Int) = "x".repeat(n)
        val daily = fine.copy(repeat = PlanRepeat.Daily); val interval = fine.copy(repeat = PlanRepeat.Interval); val check = fine.copy(condition = "c")
        val custom = fine.copy(executionWindow = PlanExecutionWindow.Custom)
        listOf(fine.copy(content = x(4_000)), fine.copy(content = x(2_000), reminder = true), fine.copy(condition = x(2_000)), interval.copy(intervalMinutes = "1"),
            interval.copy(intervalMinutes = "525600"), check.copy(cooldownMinutes = "525600"), fine.copy(cooldownMinutes = "nonsense"), fine.copy(preauthorizedCallNumber = "5550100"),
            custom.copy(windowEnd = "24:00"), daily.copy(repeat = PlanRepeat.Weekly, weekdays = setOf(7))).forEach { save(it) }
        refused(MissingContent, fine.copy(content = " \n"))
        refused(ContentTooLong, fine.copy(content = x(4_001))); refused(ContentTooLong, fine.copy(content = x(2_001), reminder = true))
        refused(ConditionTooLong, fine.copy(condition = x(2_001)))
        refused(ReminderWithCondition, check.copy(reminder = true))
        refused(InvalidZone, fine.copy(zone = "Mars/Base"))
        refused(InvalidExecutionWindow, custom.copy(windowStart = "24:00")); refused(InvalidExecutionWindow, custom.copy(windowEnd = "22:00")); refused(InvalidExecutionWindow, custom.copy(executionZone = "Mars/Base"))
        listOf("", "2026-02-30 10:00", "tomorrow").forEach { refused(InvalidFirstTime, fine.copy(firstAt = it)) }
        listOf("0", "525601", "", "1.5", "99999999999999999999").forEach { refused(InvalidInterval, interval.copy(intervalMinutes = it)); if (it != "") refused(InvalidCooldown, check.copy(cooldownMinutes = it)) }
        refused(TimeNotFuture, fine.copy(firstAt = "2026-06-08 09:00"))
        refused(InvalidWeekdays, daily.copy(repeat = PlanRepeat.Weekly)); refused(InvalidWeekdays, daily.copy(repeat = PlanRepeat.Weekly, weekdays = setOf(1, 8)))
        refused(InvalidClock, daily.copy(clock = "08:00,"))
        refused(InvalidCallNumber, fine.copy(preauthorizedCallNumber = "112"))
    }

    @Test fun theFirstProblemWins() {
        var draft = PlanDraft(content = "", condition = "x".repeat(2_001), zone = "?", executionWindow = PlanExecutionWindow.Custom, windowStart = "?", firstAt = "?", repeat = PlanRepeat.Interval,
            intervalMinutes = "0", cooldownMinutes = "0", preauthorizedCallNumber = "0")
        refused(MissingContent, draft); draft = draft.copy(content = "goal")
        refused(ConditionTooLong, draft); draft = draft.copy(condition = "c")
        refused(InvalidZone, draft); draft = draft.copy(zone = "UTC", executionZone = "UTC")
        refused(InvalidExecutionWindow, draft); draft = draft.copy(windowStart = "22:00")
        refused(InvalidFirstTime, draft); draft = draft.copy(firstAt = "2026-06-08 08:00")
        refused(InvalidInterval, draft); draft = draft.copy(intervalMinutes = "5")
        refused(TimeNotFuture, draft); draft = draft.copy(firstAt = "2026-06-08 10:00")
        refused(InvalidCooldown, draft); draft = draft.copy(cooldownMinutes = "")
        refused(InvalidCallNumber, draft)
    }

    @Test fun aNewPlanAndAnEditKeepWhatBelongsToThem() {
        val plan = editedTrigger(fine.copy(people = listOf(ODD_NAME), sendsAllowed = true), null, "new", "thread", now, TriggerSource.Model)
        assertEquals(TriggerDefinition("new", "thread", "goal", now + 3_600_000, people = listOf(ODD_NAME), sendsAllowed = true, source = TriggerSource.Model), plan)
        val fed = once.copy(miniappId = "app", miniappFeed = "feed", channelPeer = ChannelPeer("c", "s", "t"), source = TriggerSource.External)
        assertEquals(fed.copy(goal = "another"), save(fed.toPlanDraft().copy(content = " another "), fed))
    }

    @Test fun everyKindOfPlanComesOutOfTheEditorAsItWentIn() {
        val some = PlanSamples(55)
        repeat(3_000) {
            val at = some.moment()
            val plan = some.plan("p", at).let { p -> if (p.reminderText != null) p.copy(goal = p.reminderText!!, executionWindows = emptyList(), executionWindowZone = null) else p }
            val opened = at.coerceAtMost(plan.nextAtMs - 1).coerceAtLeast(0)
            assertEquals(plan.copy(calendarTimes = plan.calendarTimes.takeIf { it.size > 1 }.orEmpty()), save(plan.toPlanDraft(), plan, opened))
        }
    }

    @Test fun aReminderDropsWhatOnlyATaskHas() {
        val task = once.copy(people = listOf(ANA), openPeople = listOf("leo"), sendsAllowed = true, preauthorizedCallNumber = "5550100000", executionWindows = DEEPSEEK_OFF_PEAK_WINDOWS, executionWindowZone = "UTC")
        val reminder = save(task.toPlanDraft().copy(reminder = true), task)
        assertEquals(once.copy(reminderText = "goal"), reminder)
        assertFalse("nobody to send to", save(fine.copy(sendsAllowed = true)).sendsAllowed)
    }

    // ---- times ----

    @Test fun anUntouchedTimeKeepsItsSecondsAndTheRightHour() {
        val exact = once.copy(nextAtMs = now + 61_234)
        assertEquals(exact.nextAtMs, save(exact.toPlanDraft().copy(content = "another"), exact).nextAtMs)
        val second = daily(listOf("09:00"), NEW_YORK, 0).copy(calendarTime = null, calendarZone = null, nextAtMs = ms("2026-11-01T06:30:00Z"), executionWindows = listOf(ExecutionWindow(0, 1440)), executionWindowZone = NEW_YORK)
        for (plan in listOf(second, second.copy(intervalMs = 3_600_000))) {
            assertEquals("2026-11-01 01:30", plan.toPlanDraft().firstAt)
            assertEquals(plan, save(plan.toPlanDraft(), plan, ms("2026-11-01T05:00:00Z")))
            val copy = plan.toCopyPlanDraft(ms("2026-11-01T05:00:00Z"))
            assertEquals("also a minute later", plan.nextAtMs, save(copy, null, ms("2026-11-01T05:01:00Z")).nextAtMs)
            assertEquals("another minute was typed", ms("2026-11-01T05:40:00Z"), save(copy.copy(firstAt = "2026-11-01 01:40"), null, ms("2026-11-01T05:01:00Z")).nextAtMs)
        }
    }

    @Test fun aNewPlanBeforeTheRepeatedHourCanBeSaved() {
        val at = ms("2026-11-01T05:30:00Z")
        val draft = newPlanDraft(at, ZoneId.of(NEW_YORK)).copy(content = "goal")
        assertEquals("2026-11-01 01:30", draft.firstAt)
        assertEquals(ms("2026-11-01T06:30:00Z"), save(draft, null, at).nextAtMs)
        val over = once.copy(nextAtMs = 5, executionWindows = listOf(ExecutionWindow(0, 1440)), executionWindowZone = NEW_YORK)
        assertEquals(ms("2026-11-01T06:30:00Z"), save(over.toCopyPlanDraft(at), null, at).nextAtMs)
        assertNull("only when it is needed", newPlanDraft(now, ZoneId.of(NEW_YORK)).copiedFirstAt)
    }

    @Test fun aCopyIsAheadAndKeepsItsRhythm() {
        val seconds = once.copy(nextAtMs = now + 61_000, enabled = false)
        save(seconds.toCopyPlanDraft(now), null).let { assertEquals(now + 120_000, it.nextAtMs); assertTrue(it.enabled); assertEquals("new", it.id) }
        val hourly = once.copy(intervalMs = 3_600_000, nextAtMs = now - 600_000, executionWindows = listOf(ExecutionWindow(1320, 120)), executionWindowZone = "UTC")
        assertEquals(now + 3_000_000, save(hourly.toCopyPlanDraft(now), null).nextAtMs)
        assertEquals("an hour from now", now + 3_600_000, save(once.copy(nextAtMs = 5).toCopyPlanDraft(now), null).nextAtMs)
    }

    @Test fun anOverduePlanCanBeEditedButNotTurnedOnThatWay() {
        val over = once.copy(nextAtMs = now - 5_000, enabled = false)
        assertEquals("another", save(over.toPlanDraft().copy(content = "another"), over).goal)
        refused(TimeNotFuture, over.toPlanDraft().copy(enabled = true), over)
        val waits = over.copy(enabled = true, idleOnly = true)
        assertEquals(waits, save(waits.toPlanDraft(), waits))
    }

    @Test fun anOverdueIntervalCanGetAnotherInterval() {
        val over = once.copy(nextAtMs = now - 5_000, intervalMs = 3_600_000, enabled = false)
        assertEquals(over.copy(intervalMs = 1_800_000), save(over.toPlanDraft().copy(intervalMinutes = "30"), over))
        refused(TimeNotFuture, over.toPlanDraft().copy(intervalMinutes = "30", enabled = true), over)
        refused(TimeNotFuture, over.toPlanDraft().copy(repeat = PlanRepeat.Once), over)
    }

    @Test fun anIntervalThatIsNoWholeMinuteStaysAsItIs() {
        for (exact in listOf(90_000L, 30_000L)) {
            val plan = once.copy(intervalMs = exact, conditionGoal = "c", cooldownMs = exact)
            assertEquals(plan.copy(goal = "another"), save(plan.toPlanDraft().copy(content = "another"), plan))
        }
        val plan = once.copy(intervalMs = 90_000)
        assertEquals(120_000L, save(plan.toPlanDraft().copy(intervalMinutes = "2"), plan).intervalMs)
    }

    @Test fun aStartWeeksAwayStaysWhileTheRuleStays() {
        val plan = daily(listOf("09:00"), "UTC", ms("2026-06-30T09:00:00Z"))
        assertEquals(plan.nextAtMs, save(plan.toPlanDraft().copy(content = "another"), plan).nextAtMs)
        assertEquals(now + 3_600_000, save(plan.toPlanDraft().copy(clock = "10:00"), plan).nextAtMs)
        assertEquals(now + 86_400_000, editedTrigger(plan.toPlanDraft(), plan, "", "", now, preserveFutureCalendarStart = false).nextAtMs)
    }

    @Test fun aRunThatWaitsForItsWindowSurvivesAnotherText() {
        val waits = daily(listOf("09:00"), "UTC", now).copy(executionWindows = listOf(ExecutionWindow(1320, 120)), executionWindowZone = "UTC")
        val draft = waits.toPlanDraft()
        assertEquals(now, save(draft.copy(content = "another"), waits, now + 5).nextAtMs)
        assertEquals("another clock replaces it", now + 3_600_000, save(draft.copy(clock = "10:00"), waits, now + 5).nextAtMs)
        val none = waits.copy(executionWindows = emptyList(), executionWindowZone = null)
        assertEquals("a window that is new drops it", now + 86_400_000, save(draft, none, now + 5).nextAtMs)
        val idle = none.copy(idleOnly = true)
        assertEquals(now, save(idle.toPlanDraft(), idle, now + 5).nextAtMs)
        assertEquals(now + 86_400_000, save(idle.toPlanDraft().copy(whenIdle = false), idle, now + 5).nextAtMs)
    }

    @Test fun severalWindowsOfAnOldPlanStayWhenNobodyTouchesThem() {
        val windows = listOf(ExecutionWindow(60, 120, listOf(1)), ExecutionWindow(600, 660))
        val plan = daily(listOf("09:00"), "UTC", now + 5).copy(executionWindows = windows, executionWindowZone = NEW_YORK)
        assertEquals(windows, save(plan.toPlanDraft().copy(content = "another"), plan).executionWindows)
        assertEquals(listOf(ExecutionWindow(120, 180)), save(plan.toPlanDraft().copy(windowStart = "02:00", windowEnd = "03:00"), plan).executionWindows)
    }

    @Test fun theZoneOfTheClockAndOfTheWindowStayApart() {
        val plan = daily(listOf("09:00"), "Asia/Kolkata", ms("2026-06-09T03:30:00Z")).copy(executionWindows = listOf(ExecutionWindow(1320, 120)), executionWindowZone = NEW_YORK)
        plan.toPlanDraft().let { assertEquals("Asia/Kolkata" to NEW_YORK, it.zone to it.executionZone); assertEquals(plan, save(it, plan)) }
        val typed = save(once.toPlanDraft().copy(firstAt = "2026-06-08 21:00", zone = "Asia/Kolkata"), once)
        assertEquals(ms("2026-06-08T15:30:00Z"), typed.nextAtMs)
    }

    @Test fun aPlanThisPhoneCannotReadOpensInTheEditorAndCanBeCorrected() {
        val zone = daily(listOf("09:00"), "Mars/Base", now + 5)
        refused(InvalidZone, zone.toPlanDraft(), zone)
        assertEquals("UTC", save(zone.toPlanDraft().copy(zone = "UTC"), zone).calendarZone)
        val clock = daily(listOf("25:99"), "UTC", now + 5)
        assertEquals("25:99", clock.toPlanDraft().clock); refused(InvalidClock, clock.toPlanDraft(), clock)
        zone.toCopyPlanDraft(now); clock.toCopyPlanDraft(now)
        assertEquals(local, once.toPlanDraft().zone)
    }

    @Test fun callNumbersAreFullNumbers() {
        assertEquals("+919555511111", normalizedCallNumber(" +91 (95555)-111.11 "))
        listOf("112", "*#06#", "555010000a", "1".repeat(16), "555\t0100000", "").forEach { assertNull(it, normalizedCallNumber(it)) }
    }

    @Test fun severalNumbersAreKeptInOneTextAndOneWrongOneSpoilsIt() {
        assertEquals("+919555511111;5550100000", normalizedCallNumbers("+91 95555 11111; 555-010-0000;+919555511111"))
        listOf("", ";", "+919555511111;112", "+919555511111;x").forEach { assertNull(it, normalizedCallNumbers(it)) }
        assertEquals(listOf("+919555511111"), callNumbers("+919555511111;112"))
    }
}
