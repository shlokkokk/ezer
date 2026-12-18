package com.shlok.ezer.task

import com.shlok.ezer.R
import com.shlok.ezer.i18n.EnglishTexts
import com.shlok.ezer.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UnlockFailureLineTest {
    @get:Rule val texts = EnglishTexts()

    
    @Test
    fun pausedAppendsHowToResume() {
        val base = tr(R.string.device_local_unlock_failed)
        assertEquals(base + " " + tr(R.string.device_local_unlock_paused), unlockFailureLine(paused = true))
    }

    
    @Test
    fun notPausedKeepsTheOriginalLine() {
        assertEquals(tr(R.string.device_local_unlock_failed), unlockFailureLine(paused = false))
    }
}
