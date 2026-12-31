package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.run.PhonePause
import kotlinx.coroutines.test.runTest
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskMomentTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = 1_798_634_400_000L // 2026-12-30 18:10 there
    private val none = DeskBackground { null }

    @Test
    fun theTimeIsAlwaysKnown() = runTest {
        assertEquals("Now: Wednesday 2026-12-30 18:10 (Asia/Kolkata)", none.atMoment({ now }, { zone }).render(""))
    }

    @Test
    fun schedulesOfThisConversationComeFirst() = runTest {
        val plans = listOf(
            DeskSchedule("Water plants", now, on = true, repeats = true, here = false),
            DeskSchedule("Wake me\nif it rains", now + 60_000, on = false, repeats = false, here = true),
        )
        val text = none.atMoment({ now }, { zone }) { plans }.render("")!!
        assertEquals(listOf("- Wake me if it rains; paused; set in this conversation", "- Water plants; next Wednesday 2026-12-30 18:10; repeats"),
            text.lines().takeLast(2))
    }

    @Test
    fun aPlanFileThatCannotBeReadLeavesTheRest() = runTest {
        val text = DeskBackground { "Current tasks: x" }.atMoment({ now }, { zone }) { error("broken") }.render("")!!
        assertTrue(text, text.startsWith("Now: ") && text.endsWith("Current tasks: x"))
    }

    @Test
    fun manySchedulesAreCounted() = runTest {
        val text = none.atMoment({ now }, { zone }) { List(15) { DeskSchedule("p$it", now, true, false, false) } }.render("")!!
        assertTrue(text, text.endsWith("- and 3 more"))
    }

    @Test
    fun aPauseOfPhoneControlIsTold() = runTest {
        val hour = none.atMoment({ now }, { zone }, pause = { PhonePause(now + 3_600_000) }).render("")!!
        assertTrue(hour, "PAUSED by the user, until Wednesday 2026-12-30 19:10." in hour)
        val open = none.atMoment({ now }, { zone }, pause = { PhonePause(null) }).render("")!!
        assertTrue(open, "until they turn it on again" in open)
        assertTrue("PAUSED" !in none.atMoment({ now }, { zone }).render("")!!)
    }
}
