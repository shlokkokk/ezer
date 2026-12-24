package com.shlok.ezer.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h360dp-xhdpi")
class ThemeWipeTest {
    @get:Rule val compose = createComposeRule()

    private var look by mutableStateOf(Color.White to "one")
    private var time = 10_000_000_000L
    private var pictures = 0
    private var shown = look

    private fun show(reduceMotion: Boolean = false, picture: ImageBitmap? = white()) {
        compose.setContent {
            ThemeWipe(look, colours = { it.first }, reduceMotion, picture = { pictures++; picture }, now = { time }) { now ->
                shown = now
                Box(Modifier.fillMaxSize().background(now.first).testTag("page"))
            }
        }
    }

    /** The window as it was. */
    private fun white() = ImageBitmap(720, 720).also { Canvas(it).drawRect(0f, 0f, 720f, 720f, Paint().apply { color = Color.White }) }

    private fun change(to: Pair<Color, String>) {
        compose.runOnUiThread { look = to }
        Snapshot.sendApplyNotifications()
    }

    private fun tap() = compose.onNodeWithTag("page").performTouchInput { click(Offset(100f, 100f)) }

    @Test
    fun aTapSpreadsTheNewColoursAndThenThePictureIsGone() {
        show()
        tap()
        compose.mainClock.autoAdvance = false
        change(Color.Black to "one")
        compose.mainClock.advanceTimeBy(160)
        compose.onNodeWithTag("theme-wipe").assertExists()
        assertEquals(Color.Black, shown.first)
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "theme-wipe.png"))
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag("theme-wipe").assertDoesNotExist()
        assertEquals(1, pictures)
    }

    @Test
    fun aChangeNobodyTappedForSwitchesAtOnce() {
        show()
        tap()
        time += 5_000_000_000L
        change(Color.Black to "one")
        compose.waitForIdle()
        assertEquals(Color.Black, shown.first)
        assertEquals(0, pictures)
    }

    @Test
    fun reducedMotionAndAMissingPictureSwitchAtOnce() {
        show(picture = null)
        tap()
        change(Color.Black to "one")
        compose.waitForIdle()
        assertEquals(Color.Black, shown.first)
        compose.onNodeWithTag("theme-wipe").assertDoesNotExist()
    }

    @Test
    fun whatIsNotAColourChangesWithoutAPicture() {
        show()
        tap()
        change(Color.White to "two")
        compose.waitForIdle()
        assertEquals("two", shown.second)
        assertEquals(0, pictures)
    }

    @Test
    fun aSecondChangeWhileTheFirstStillSpreadsEndsInTheLastLook() {
        show()
        tap()
        compose.mainClock.autoAdvance = false
        change(Color.Black to "one")
        compose.mainClock.advanceTimeBy(100)
        change(Color.White to "one")
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(Color.White, shown.first)
        compose.onNodeWithTag("theme-wipe").assertDoesNotExist()
    }
}
