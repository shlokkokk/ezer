package com.shlok.ezer.task

import com.shlok.ezer.task.R as TaskR
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.i18n.EnglishTexts
import com.shlok.ezer.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SeatWaitCopyTest {
    @get:Rule val texts = EnglishTexts()

    @Test
    fun seatWaitCopyNamesHolder() {
        val copy = seatWaitCopy("buy groceries")
        assertTrue(copy, copy.contains("buy groceries"))
        assertEquals(tr(TaskR.string.task_waiting_seat, "buy groceries"), copy)
    }

    @Test
    fun seatWaitCopyFallsBackWithoutTitle() {
        val other = tr(TaskR.string.task_waiting_seat_other)
        assertEquals(other, seatWaitCopy(null))
        assertEquals(other, seatWaitCopy("  "))
    }

    @Test
    fun jumpTargetPrefersRef() {
        assertEquals("holder", TaskState.Held(GateReason.waitingSeat("etc“buy groceries”finish with the phone", "holder")).jumpTarget("own"))
        assertEquals("own", TaskState.Held(GateReason.waitingSeat("waiting for another task to finish with the phone", null)).jumpTarget("own"))
        assertEquals("own", TaskState.Running(step = 1, note = "").jumpTarget("own"))
    }
}
