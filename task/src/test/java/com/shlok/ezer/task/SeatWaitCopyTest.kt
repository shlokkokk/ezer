package com.shlok.ezer.task

import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

class SeatWaitCopyTest {
    @get:Rule val texts = EnglishStrings()

    @Test
    fun seatWaitCopyNamesHolder() {
        val copy = seatWaitCopy("buy groceries")
        assertTrue(copy, copy.contains("buy groceries"))
        assertEquals(S.taskEngine.waitingSeat(title = "buy groceries"), copy)
    }

    @Test
    fun seatWaitCopyFallsBackWithoutTitle() {
        val other = S.taskEngine.waitingSeatOther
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
