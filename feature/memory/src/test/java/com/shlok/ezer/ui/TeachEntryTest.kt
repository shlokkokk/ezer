package com.shlok.ezer.ui

import com.shlok.ezer.core.engine.teach.TeachPhase
import com.shlok.ezer.core.engine.teach.TeachSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.teach.ui.showDone

class TeachEntryTest {
    private fun saved(goal: String) = TeachSession(id = "s1", goal = goal, phase = TeachPhase.Saved)

    
    @Test fun aNewGoalBringsBackTheIntroInsteadOfTheOldDonePage() {
        assertFalse(showDone(saved("search home renovation on the notes app"), "find a charging station on the map"))
    }

    @Test fun enteringWithoutANewGoalStaysOnTheDonePage() {
        assertTrue(showDone(saved("search home renovation on the notes app"), null))
        assertTrue(showDone(saved("search home renovation on the notes app"), ""))
        assertTrue(showDone(saved("search home renovation on the notes app"), "search home renovation on the notes app"))
    }

    @Test fun onlyTheSavedPageIsDone() {
        assertFalse(showDone(saved("goal").copy(phase = TeachPhase.Recording), "another goal"))
        assertFalse(showDone(null, "another goal"))
    }
}
