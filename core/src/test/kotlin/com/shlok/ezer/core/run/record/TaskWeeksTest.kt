package com.shlok.ezer.core.run.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

class TaskWeeksTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 25) // A Friday.

    private fun run(day: LocalDate, outcome: String = "succeeded", judged: String? = null, tokens: Long = 10, hour: Int = 12) = RunMetrics(
        startedAtMs = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli(), totalMs = 1_000, outcome = outcome, judged = judged, inputTokens = tokens)

    private fun of(vararg runs: RunMetrics, first: DayOfWeek = DayOfWeek.MONDAY, kept: Int = 500) = TaskWeeks.of(runs.toList(), today, zone, first, kept)

    @Test fun stoppedIsNotFailed() {
        val w = of(run(today), run(today, "unverified"), run(today, "failed"), run(today, "cancelled"), run(today, "succeeded", "not_possible"), run(today, "unfinished"))!!.weeks.single()
        assertEquals(listOf(2, 3, 1), listOf(w.done, w.failed, w.stopped))
        assertEquals(0.4, w.rate!!, 0.001)
        assertEquals(6_000L to 60L, w.ms to w.tokens)
    }

    @Test fun aWeekWithNothingButStoppedTasksHasNoRate() = assertNull(of(run(today, "cancelled"))!!.weeks.single().rate)

    @Test fun weeksWithoutTasksAreShownAndEachBeginsWhereTheCountrySaysSo() {
        val old = today.minusDays(16)
        assertEquals(listOf(1, 0, 1), of(run(today), run(old))!!.weeks.map { it.done })
        assertEquals(LocalDate.of(2026, 12, 21), of(run(today))!!.weeks[0].from)
        assertEquals(LocalDate.of(2026, 12, 20), of(run(today), first = DayOfWeek.SUNDAY)!!.weeks[0].from)
        assertEquals(old, of(run(today), run(old))!!.since)
    }

    @Test fun theDayIsThatOfThePhone() =
        assertEquals("Monday at 00:00 here is still Sunday in UTC", 1, of(run(LocalDate.of(2026, 12, 21), hour = 0))!!.weeks.size)

    @Test fun previewsAndWrongClocksDoNotCount() {
        assertEquals(1, of(run(today), run(today, "preview"), run(today, judged = "preview"), run(today.plusDays(40)))!!.weeks.single().done)
        assertNull(of(run(today.plusDays(40))))
        assertNull(of())
    }

    @Test fun onlyTheLastWeeksAndTheLimitOfTheListIsTold() {
        assertEquals(TaskWeeks.SHOWN, of(run(today), run(today.minusDays(400)))!!.weeks.size)
        assertTrue(of(run(today), run(today), kept = 2)!!.cut)
        assertFalse(of(run(today))!!.cut)
    }
}
