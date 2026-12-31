package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.trigger.TriggerDefinition
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanTimesTest {
    private fun next(clocks: List<String>, zone: String, after: String, days: List<Int> = emptyList()) =
        Instant.ofEpochMilli(nextCalendarAt(clocks, zone, days, ms(after))).toString()

    @Test fun clocksAreSortedWithoutDuplicatesAndRefusedWhenBroken() {
        assertEquals(listOf("08:00", "20:00"), normalizedCalendarTimes(listOf("20:00", " 08:00:00", "08:00")))
        listOf(emptyList(), listOf("8:00"), listOf("24:00"), listOf("25:00"), listOf("08:00:01"), listOf("08:00", "")).forEach {
            assertThrows(it.toString(), Exception::class.java) { normalizedCalendarTimes(it) }
        }
        assertEquals("08:00, 09:00, 20:00", normalizedClockText(planClockEntries("20:00;08:00\u060C09:00\n08:00")!!))
        assertNull("never a partial list", planClockEntries("08:00,"))
        assertEquals("", normalizedClockText(emptyList()))
    }

    @Test fun theClockOnTheWallStaysOverSummerTime() {
        assertEquals("2026-03-07T14:00:00Z", next(listOf("09:00"), NEW_YORK, "2026-03-06T20:00:00Z"))
        assertEquals("2026-03-08T13:00:00Z", next(listOf("09:00"), NEW_YORK, "2026-03-07T14:00:00Z"))
    }

    @Test fun twoClocksThatMeetInAGapRunOnce() {
        val clocks = listOf("02:30", "03:30")
        assertEquals("2026-03-08T07:30:00Z", next(clocks, NEW_YORK, "2026-03-08T00:00:00Z").also { assertEquals("03:30", Instant.parse(it).atZone(ZoneId.of(NEW_YORK)).toLocalTime().toString()) })
        assertEquals("2026-03-09T06:30:00Z", next(clocks, NEW_YORK, "2026-03-08T07:30:00Z"))
    }

    @Test fun aClockInTheRepeatedHourRunsOnce() {
        assertEquals("2026-11-01T05:30:00Z", next(listOf("01:30"), NEW_YORK, "2026-11-01T00:00:00Z"))
        assertEquals("2026-11-02T06:30:00Z", next(listOf("01:30"), NEW_YORK, "2026-11-01T05:30:00Z"))
    }

    @Test fun aWeeklyClockThatJustPassedComesBackInAWeek() {
        assertEquals("2026-06-15T09:00:00Z", next(listOf("09:00"), "UTC", "2026-06-08T09:00:00Z", listOf(1)))
        assertEquals("2026-06-08T09:00:00Z", next(listOf("09:00"), "UTC", "2026-06-08T08:59:59.999Z", listOf(1, 1)))
        assertThrows(IllegalArgumentException::class.java) { nextCalendarAt(emptyList(), "UTC", emptyList(), 0) }
        assertThrows(Exception::class.java) { nextCalendarAt("09:00", "Mars/Base", emptyList(), 0) }
        assertThrows(IllegalStateException::class.java) { nextCalendarAt("09:00", "UTC", listOf(8), 0) }
    }

    @Test fun walkingAheadMeetsEveryDayOnceInEveryPlace() {
        for (zone in PLACES) for (clock in listOf("00:00", "00:30", "02:15", "12:00", "23:45")) {
            var at = ms("2011-06-01T00:00:00Z")
            val dates = List(800) { nextCalendarAt(clock, zone, emptyList(), at).also { assertTrue(it > at); at = it } }.map { Instant.ofEpochMilli(it).atZone(ZoneId.of(zone)).toLocalDate() }
            assertEquals("$zone $clock", 800, dates.toSet().size)
            dates.zipWithNext { a, b -> if (b != a.plusDays(1)) assertEquals("$zone $clock", LocalDate.parse("2011-12-31"), b) }
        }
    }

    // ---- windows ----

    private fun opens(window: ExecutionWindow, zone: String, at: String) = Instant.ofEpochMilli(nextExecutionWindowAt(listOf(window), zone, ms(at))).toString()

    @Test fun aWindowOverMidnightBelongsToTheDayItOpens() {
        val friday = ExecutionWindow(1320, 120, listOf(5))
        assertEquals("2026-06-13T01:00:00Z", opens(friday, "UTC", "2026-06-13T01:00:00Z"))
        assertEquals("2026-06-19T22:00:00Z", opens(friday, "UTC", "2026-06-14T01:00:00Z"))
        assertEquals("the end is outside", "2026-06-19T22:00:00Z", opens(friday, "UTC", "2026-06-13T02:00:00Z"))
        assertEquals("2026-06-13T01:59:59.999Z", opens(friday, "UTC", "2026-06-13T01:59:59.999Z"))
        assertEquals("2026-06-12T22:00:00Z", opens(friday, "UTC", "2026-06-12T21:59:59.999Z"))
    }

    @Test fun aWindowInAGapIsSkippedThatDay() {
        assertEquals("2026-03-09T06:30:00Z", opens(ExecutionWindow(150, 180), NEW_YORK, "2026-03-08T06:00:00Z"))
    }

    @Test fun aWeeklyWindowInAGapOpensAWeekLater() {
        assertEquals("2026-03-15T06:30:00Z", opens(ExecutionWindow(150, 180, listOf(7)), NEW_YORK, "2026-03-02T12:00:00Z"))
    }

    @Test fun ownWindowsAreCheckedAndMayEndAtMidnight() {
        assertEquals(ExecutionWindow(1320, 120), customExecutionWindow("22:00", "02:00"))
        assertEquals(ExecutionWindow(0, 1440), customExecutionWindow("00:00", "24:00"))
        assertEquals("24:00", formatExecutionWindowMinute(1440))
        listOf("24:00" to "02:00", "10:00" to "10:00", "x" to "10:00").forEach { (start, end) -> assertThrows(Exception::class.java) { customExecutionWindow(start, end) } }
        assertThrows(IllegalArgumentException::class.java) { nextExecutionWindowAt(emptyList(), "UTC", 0) }
        assertThrows(IllegalArgumentException::class.java) { nextExecutionWindowAt(listOf(ExecutionWindow(5, 5)), "UTC", 0) }
    }

    @Test fun offPeakHasExactBorders() {
        fun open(at: String) = nextExecutionWindowAt(DEEPSEEK_OFF_PEAK_WINDOWS, DEEPSEEK_OFF_PEAK_ZONE, ms(at)) == ms(at)
        listOf("2026-06-08T00:59:59.999Z", "2026-06-08T04:00:00Z", "2026-06-08T10:00:00Z", "2026-06-13T07:00:00Z").forEach { assertTrue(it, open(it)) }
        listOf("2026-06-08T01:00:00Z", "2026-06-08T06:00:00Z", "2026-06-08T09:59:59.999Z").forEach { assertFalse(it, open(it)) }
    }

    // ---- preview ----

    @Test fun thePreviewShowsWhenItReallyRuns() {
        val night = daily(listOf("09:00"), "UTC", ms("2026-06-08T09:00:00Z")).copy(executionWindowZone = "UTC", executionWindows = listOf(ExecutionWindow(1320, 120)))
        assertEquals(listOf(ms("2026-06-08T22:00:00Z"), ms("2026-06-09T22:00:00Z")), upcoming(night, ms("2026-06-08T10:00:00Z"), 2))
        val hourly = TriggerDefinition("p", "chat", "goal", ms("2026-06-08T09:00:00Z"), 3_600_000).copy(executionWindowZone = "UTC", executionWindows = listOf(ExecutionWindow(1320, 120)))
        assertEquals("several due times in a closed window are one run", listOf("22:00", "23:00").map { ms("2026-06-08T$it:00Z") }, upcoming(hourly, ms("2026-06-08T09:30:00Z"), 2))
        val once = TriggerDefinition("p", "chat", "goal", 1_000)
        assertEquals(listOf(1_000L), upcoming(once, 5_000, 4))
        assertEquals("a waiting plan is never shown in the past", ms("2026-06-08T22:00:00Z"),
            upcoming(once.copy(executionWindowZone = "UTC", executionWindows = listOf(ExecutionWindow(1320, 120))), ms("2026-06-08T10:00:00Z"), 1).single())
        assertTrue(upcoming(once, 0, 0).isEmpty())
    }

    @Test fun aTimeThatIsExactlyNowCountsForClocksAndIntervals() {
        val now = ms("2026-06-08T09:00:00Z")
        assertEquals(now, upcoming(daily(listOf("09:00"), "UTC", now - 86_400_000), now, 1).single())
        assertEquals(now, upcoming(TriggerDefinition("p", "chat", "goal", now - 7_200_000, 3_600_000), now, 1).single())
    }

    @Test fun aPlanThatCannotBeReadHasNoPreviewAndDoesNotThrow() {
        assertTrue(upcoming(daily(listOf("09:00"), "Mars/Base", 5), 0, 3).isEmpty())
        assertFalse(daily(listOf("25:99"), "UTC", 5).hasReadableTime())
    }

    @Test fun theLastMomentThereIsDoesNotOverflow() {
        val end = TriggerDefinition("p", "chat", "goal", Long.MAX_VALUE)
        assertEquals(listOf(Long.MAX_VALUE), upcoming(end, 0, 3))
        assertEquals(listOf(Long.MAX_VALUE), upcoming(end.copy(intervalMs = Long.MAX_VALUE), 0, 3))
        assertEquals(end, editedTrigger(end.toPlanDraft(), end, "", "", 0))
        assertEquals(end.intervalMs, PlanBook(com.shlok.ezer.core.trigger.TriggerSnapshot(listOf(end), emptyList())).get("p")!!.intervalMs)
        end.toCopyPlanDraft(0)
    }
}
