package com.shlok.ezer.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w300dp-h200dp-xhdpi")
class FoundTextTest {
    @get:Rule val compose = createComposeRule()

    private var found by mutableStateOf(listOf(0..2))
    private var accent = 0

    private fun show(reduceMotion: Boolean = false) = compose.setContent {
        EzerTheme(dark = false, reduceMotion = reduceMotion) {
            accent = EzerTheme.colors.accent.toArgb()
            FoundText("Voice services", found, Modifier.testTag("text").width(250.dp).padding(8.dp), style = EzerType.Body, color = EzerTheme.colors.ink2)
        }
    }

    /** How far right the pen has come. */
    private fun pen(): Int {
        val bitmap = compose.onNodeWithTag("text").captureToImage().asAndroidBitmap()
        return (0 until bitmap.width).lastOrNull { x -> (0 until bitmap.height).any { y -> bitmap.getPixel(x, y) == accent } } ?: 0
    }

    @Test fun theLineGrowsWithWhatIsTyped() {
        compose.mainClock.autoAdvance = false
        show()
        val start = pen()
        compose.mainClock.advanceTimeBy(2_000)
        val three = pen()
        compose.runOnUiThread { found = listOf(0..4) }
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(32)
        val onTheWay = pen()
        compose.mainClock.advanceTimeBy(2_000)
        val five = pen()
        assertTrue("$start < $three <= $onTheWay < $five", start < three && three <= onTheWay && onTheWay < five)
    }

    @Test fun withReducedMotionItIsThereAtOnce() {
        compose.mainClock.autoAdvance = false
        show(reduceMotion = true)
        compose.mainClock.advanceTimeByFrame()
        val first = pen()
        compose.mainClock.advanceTimeBy(2_000)
        assertTrue(first > 0)
        assertEquals(first, pen())
    }

    private fun measured(text: String, width: Int, maxLines: Int = 9, look: (TextLayoutResult) -> Unit) {
        compose.setContent {
            val layout = rememberTextMeasurer().measure(text, EzerType.Body, constraints = Constraints(maxWidth = width), maxLines = maxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            look(layout)
        }
        compose.waitForIdle()
    }

    @Test fun aMatchAcrossTwoLinesGetsTwoStrokes() = measured("Notifications notifications", 260) {
        val lines = penLines(it, listOf(8..20))
        assertEquals(2, lines.size)
        assertTrue(lines[0].at.bottom < lines[1].at.bottom)
    }

    @Test fun whatIsCutOffIsNotUnderlined() = measured("Voice services and voice packs for the phone", 200, maxLines = 1) {
        assertEquals(emptyList<PenLine>(), penLines(it, listOf(38..42)))
    }

    @Test fun rightToLeftTextIsUnderlinedFromTheRight() = measured("الصوت والمكالمات", 600) {
        assertTrue(penLines(it, listOf(0..4)).single().toLeft)
    }
}
