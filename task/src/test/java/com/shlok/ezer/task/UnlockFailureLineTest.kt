package com.shlok.ezer.task

import com.shlok.ezer.task.R as TaskR
import com.shlok.ezer.i18n.EnglishTexts
import com.shlok.ezer.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UnlockFailureLineTest {
    @get:Rule val texts = EnglishTexts()

    
    @Test
    fun pausedAppendsHowToResume() {
        val base = tr(TaskR.string.device_local_unlock_failed)
        assertEquals(base + " " + tr(TaskR.string.device_local_unlock_paused), unlockFailureLine(paused = true))
    }

    
    @Test
    fun notPausedKeepsTheOriginalLine() {
        assertEquals(tr(TaskR.string.device_local_unlock_failed), unlockFailureLine(paused = false))
    }
}
