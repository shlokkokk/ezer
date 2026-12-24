package com.shlok.ezer.ui.theme

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalView
import com.shlok.ezer.platform.TouchFeedback
import com.shlok.ezer.platform.TouchFeedback.Moment

/** The short vibrations of a page. [EzerTheme] also hands it to Compose, so its own long presses follow our switch too. */
class EzerHaptics internal constructor(private val view: View) : HapticFeedback {
    fun perform(moment: Moment) = TouchFeedback.perform(view, moment)

    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = perform(
        when (hapticFeedbackType) {
            HapticFeedbackType.ToggleOn -> Moment.ToggleOn
            HapticFeedbackType.ToggleOff -> Moment.ToggleOff
            HapticFeedbackType.Confirm -> Moment.Done
            HapticFeedbackType.Reject -> Moment.Rejected
            HapticFeedbackType.GestureEnd -> Moment.Drop
            HapticFeedbackType.GestureThresholdActivate -> Moment.Threshold
            // Moving the handles while selecting text ticks for every letter.
            HapticFeedbackType.TextHandleMove, HapticFeedbackType.SegmentTick, HapticFeedbackType.SegmentFrequentTick -> Moment.Slot
            else -> Moment.LongPress
        },
    )
}

@Composable
fun rememberHaptics(): EzerHaptics {
    val view = LocalView.current
    return remember(view) { EzerHaptics(view) }
}
