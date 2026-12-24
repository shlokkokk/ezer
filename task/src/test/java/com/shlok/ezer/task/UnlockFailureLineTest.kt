package com.shlok.ezer.task

import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

class UnlockFailureLineTest {
    @get:Rule val texts = EnglishStrings()

    
    @Test
    fun pausedAppendsHowToResume() {
        val base = S.taskEngine.deviceLocalUnlockFailed
        assertEquals(base + " " + S.taskEngine.deviceLocalUnlockPaused, unlockFailureLine(paused = true))
    }

    
    @Test
    fun notPausedKeepsTheOriginalLine() {
        assertEquals(S.taskEngine.deviceLocalUnlockFailed, unlockFailureLine(paused = false))
    }
}
