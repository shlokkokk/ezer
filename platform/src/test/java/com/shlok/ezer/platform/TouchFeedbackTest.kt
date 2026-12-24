package com.shlok.ezer.platform

import android.view.HapticFeedbackConstants
import com.shlok.ezer.platform.TouchFeedback.Moment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchFeedbackTest {
    /** The first Android version that knows each effect. An unknown one does nothing at all, so it must never be asked for. */
    private val since = mapOf(
        HapticFeedbackConstants.LONG_PRESS to 3, HapticFeedbackConstants.CLOCK_TICK to 21, HapticFeedbackConstants.CONTEXT_CLICK to 23,
        HapticFeedbackConstants.GESTURE_START to 30, HapticFeedbackConstants.GESTURE_END to 30, HapticFeedbackConstants.CONFIRM to 30,
        HapticFeedbackConstants.REJECT to 30, HapticFeedbackConstants.TOGGLE_ON to 34, HapticFeedbackConstants.TOGGLE_OFF to 34,
        HapticFeedbackConstants.SEGMENT_FREQUENT_TICK to 34, HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE to 34,
    )

    @Test fun everyAndroidVersionGetsAnEffectItKnows() {
        for (sdk in 29..37) for (moment in Moment.entries) {
            assertTrue("$moment on $sdk", since.getValue(TouchFeedback.constant(moment, sdk)) <= sdk)
        }
    }

    @Test fun neverMoreThanOneInFiftyMilliseconds() {
        val limit = FeedbackLimit()
        assertTrue(limit.allows(0))
        assertFalse(limit.allows(49))
        assertTrue(limit.allows(50))
        assertEquals(5, (100L..349L).count(limit::allows))
    }
}
