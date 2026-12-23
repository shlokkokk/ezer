package com.shlok.ezer.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStopReasonTest {
    @Test fun closingMediaAfterTakeoverDoesNotReplaceHistoryOutcome() {
        val stop = CallStopReason()
        val takeover = CallText.legacy("stopped AI, the call goes to the system dialer")
        assertTrue(stop.record(takeover))
        assertFalse(stop.record(CallText.legacy("AI audio connection failed, the call is handled by the system")))
        stop.refine(CallText.legacy("reached AI call time limit"), CallText.legacy("reached the time limit, Android hung up"))
        assertEquals(takeover, stop.value)
    }

    @Test fun aGenuineMediaFailureStaysRecordedWhenCallLaterEnds() {
        val stop = CallStopReason()
        val mediaFailure = CallText.legacy("AI audio connection failed, the call is handled by the system")
        assertTrue(stop.record(mediaFailure))
        assertFalse(stop.record(CallText.legacy("call ended")))
        assertEquals(mediaFailure, stop.value)
    }

    @Test fun timeoutMayBeRefinedWithItsOwnTelecomResult() {
        val stop = CallStopReason()
        val timeout = CallText.legacy("reached AI call time limit")
        assertTrue(stop.record(timeout))
        stop.refine(timeout, CallText.legacy("reached the time limit, Android hung up"))
        assertEquals(CallText.legacy("reached the time limit, Android hung up"), stop.value)
    }
}
