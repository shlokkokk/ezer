package com.shlok.ezer.assistant

import com.shlok.ezer.core.action.ApprovalMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedWordsTest {
    @Test fun wordsWaitOnceAndNotForLong() {
        LockedWords.hold(" text Mia I am late ", now = 1_000)
        assertEquals("text Mia I am late", LockedWords.take(now = 90_000))
        assertNull("once", LockedWords.take(now = 90_001))
        LockedWords.hold("text Mia", now = 1_000)
        assertNull("too late", LockedWords.take(now = 200_000))
        LockedWords.hold("text Mia", now = 1_000)
        LockedWords.hold("  ", now = 2_000)
        assertNull("the last ones count", LockedWords.take(now = 3_000))
    }

    @Test fun aVoiceNeverUnlocksForAutonomous() {
        assertFalse(LockedWords.mayUnlockIn(ApprovalMode.Autonomous))
        for (mode in listOf(ApprovalMode.Preview, ApprovalMode.Ask, ApprovalMode.Balanced)) assertTrue(mode.name, LockedWords.mayUnlockIn(mode))
    }
}
