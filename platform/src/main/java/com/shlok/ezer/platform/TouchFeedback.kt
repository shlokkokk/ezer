package com.shlok.ezer.platform

import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import java.util.concurrent.atomic.AtomicLong

/**
 * Every short vibration of the app goes through here. Android's own "touch feedback" setting is respected by
 * [View.performHapticFeedback]; [enabled] is our switch in the appearance settings.
 */
object TouchFeedback {
    /** What happened, not how it should feel: older Android versions get the closest effect they have. */
    enum class Moment { ToggleOn, ToggleOff, Lift, Slot, Drop, Threshold, Done, Rejected, LongPress }

    /** Set once at startup. Read at every use, so the switch and a restored backup count at once. */
    @Volatile
    var enabled: () -> Boolean = { true }

    private val limit = FeedbackLimit()

    fun perform(view: View, moment: Moment) {
        if (enabled() && limit.allows(SystemClock.uptimeMillis())) view.performHapticFeedback(constant(moment, Build.VERSION.SDK_INT))
    }

    internal fun constant(moment: Moment, sdk: Int): Int = when (moment) {
        Moment.ToggleOn -> if (sdk >= 34) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.CLOCK_TICK
        Moment.ToggleOff -> if (sdk >= 34) HapticFeedbackConstants.TOGGLE_OFF else HapticFeedbackConstants.CLOCK_TICK
        Moment.Lift -> if (sdk >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.LONG_PRESS
        Moment.Slot -> if (sdk >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        Moment.Drop -> if (sdk >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK
        Moment.Threshold -> if (sdk >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CLOCK_TICK
        Moment.Done -> if (sdk >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK
        Moment.Rejected -> if (sdk >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        Moment.LongPress -> HapticFeedbackConstants.LONG_PRESS
    }
}

/** At most one vibration in [GAP_MS], or a fast drag turns into a buzz. */
internal class FeedbackLimit {
    private val last = AtomicLong(-GAP_MS)

    fun allows(now: Long): Boolean {
        val before = last.get()
        return now - before >= GAP_MS && last.compareAndSet(before, now)
    }

    internal companion object { const val GAP_MS = 50L }
}
