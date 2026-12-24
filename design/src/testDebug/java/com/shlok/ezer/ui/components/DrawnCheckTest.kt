package com.shlok.ezer.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerTheme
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
@Config(sdk = [35], qualifiers = "w200dp-h200dp-xhdpi")
class DrawnCheckTest {
    @get:Rule val compose = createComposeRule()

    private var done by mutableStateOf(false)
    private var fresh = false

    /** How many points of the picture are covered by the pen. */
    private fun ink(): Int {
        val bitmap = compose.onNodeWithTag("check").captureToImage().asAndroidBitmap()
        return (0 until bitmap.width).sumOf { x -> (0 until bitmap.height).count { y -> bitmap.getPixel(x, y) == Color.Red.hashCodeArgb() } }
    }

    private fun Color.hashCodeArgb() = android.graphics.Color.rgb((red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

    private fun show(draws: Boolean = true, reduceMotion: Boolean = false) = compose.setContent {
        EzerTheme(dark = false, reduceMotion = reduceMotion) { DrawnCheck(Color.Red, Modifier.size(48.dp).testTag("check"), draws) }
    }

    @Test
    fun aResultIsDrawnBitByBit() {
        compose.mainClock.autoAdvance = false
        show()
        val start = ink()
        compose.mainClock.advanceTimeBy(120)
        val middle = ink()
        compose.mainClock.advanceTimeBy(1_500)
        val end = ink()
        assertTrue("$start < $middle < $end", start < middle && middle < end)
    }

    @Test
    fun whatWasDoneBeforeIsThereAtOnce() {
        compose.mainClock.autoAdvance = false
        show(draws = false)
        val start = ink()
        compose.mainClock.advanceTimeBy(1_500)
        assertTrue(start > 0)
        assertEquals(start, ink())
    }

    @Test
    fun reducedMotionShowsItAtOnce() {
        compose.mainClock.autoAdvance = false
        show(reduceMotion = true)
        val start = ink()
        assertTrue(start > 0)
        compose.mainClock.advanceTimeBy(1_500)
        assertEquals(start, ink())
    }

    @Test
    fun onlyAChangeThatWasWatchedCountsAsNew() {
        compose.setContent { fresh = justTurned(done) }
        compose.waitForIdle()
        assertEquals(false, fresh)
        done = true
        compose.waitForIdle()
        assertEquals(true, fresh)
    }
}
