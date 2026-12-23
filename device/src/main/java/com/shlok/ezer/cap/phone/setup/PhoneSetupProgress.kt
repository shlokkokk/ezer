package com.shlok.ezer.cap.phone.setup

import android.view.Gravity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shlok.ezer.device.R
import com.shlok.ezer.cap.phone.a11y.OverlayPlacement
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.phone.a11y.overlayThemeWrapper
import kotlin.math.roundToInt

/** The setup hint follows the user-started navigation and never handles touches. */
internal class PhoneSetupProgress(service: ScreenAccessibility) {
    private val waiting = mutableStateOf(false)
    private val host = service.overlays()
    private val bottom = host.area().insetBottom + (12 * service.resources.displayMetrics.density).roundToInt()
    private val window = host.open(OverlayPlacement(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, y = bottom), touchable = false) {
        overlayThemeWrapper {
            val colors = MaterialTheme.colorScheme
            Surface(
                shape = CircleShape,
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!waiting.value) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = colors.primary, strokeWidth = 2.dp)
                    }
                    Text(
                        stringResource(if (waiting.value) R.string.phone_setup_confirm_prompt else R.string.phone_setup_ezer_working),
                        color = colors.onSurface,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }

    fun waitingForConfirmation(value: Boolean) { waiting.value = value }

    fun close() { window?.close() }
}
