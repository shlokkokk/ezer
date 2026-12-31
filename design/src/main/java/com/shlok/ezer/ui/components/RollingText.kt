package com.shlok.ezer.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import kotlin.math.roundToInt

/**
 * A short number that rolls to its new value when it changes: only the characters that differ move, up when [amount] grew and
 * down when it shrank. It shows its first value without moving, and is read out as one text.
 */
@Composable
fun RollingText(value: String, amount: Long, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    if (EzerTheme.reduceMotion) return Text(value, modifier, style = style, color = color, maxLines = 1)
    // A number runs from left to right in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        // A digit that rolls would take the line it stands on along, and with it all that is aligned to it.
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val line = remember(measurer, style, density) { measurer.measure("0", style, maxLines = 1).firstBaseline.roundToInt() }
        val still = Modifier.layout { measurable, constraints ->
            val row = measurable.measure(constraints)
            layout(row.width, row.height, mapOf(FirstBaseline to line, LastBaseline to line)) { row.place(0, 0) }
        }
        Row(modifier.then(still).clearAndSetSemantics { text = AnnotatedString(value) }) {
            value.forEachIndexed { i, char ->
                // Counted from the end, so the ones stay the ones when a digit is added in front.
                key(value.length - i) {
                    AnimatedContent(
                        char to amount,
                        transitionSpec = {
                            val up = targetState.second >= initialState.second
                            val roll = EzerMotion.standard<IntOffset>(false)
                            val fade = EzerMotion.quick<Float>(false)
                            (slideInVertically(roll) { if (up) it else -it } + fadeIn(fade) togetherWith
                                slideOutVertically(roll) { if (up) -it else it } + fadeOut(fade)) using SizeTransform(clip = false)
                        },
                        contentKey = { it.first }, label = "digit",
                    ) { (shown, _) -> Text(shown.toString(), style = style, color = color, maxLines = 1) }
                }
            }
        }
    }
}
