package com.shlok.ezer.task.ui

import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlanFailureReasonTest {
    private fun window(state: TriggerWindowState, reason: String?) =
        TriggerWindow(triggerId = "p1", dueAtMs = 1L, claimedAtMs = 1L, state = state, reason = reason)

    
    @Test fun failedWindowShowsItsRecordedReason() {
        assertEquals("the model is not set up", failedReason(window(TriggerWindowState.Failed, "the model is not set up")))
    }

    
    @Test fun blankReasonsAndOtherStatesShowNoReason() {
        assertNull(failedReason(window(TriggerWindowState.Failed, null)))
        assertNull(failedReason(window(TriggerWindowState.Failed, "  \n ")))
        assertNull(failedReason(window(TriggerWindowState.Skipped, "condition_not_met")))
        assertEquals("the page will not open try again another time", failedReason(window(TriggerWindowState.Failed, " the page will not open\ntry again another time ")))
    }
}
