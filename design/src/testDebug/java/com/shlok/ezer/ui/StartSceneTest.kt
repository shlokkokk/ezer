package com.shlok.ezer.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.ui.components.StartScene
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class StartSceneTest {
    @get:Rule val compose = createComposeRule()

    private var shown by mutableStateOf(true)
    private var taps = 0

    private fun start(first: Boolean, look: GalleryLook = GalleryLook()) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            GalleryFrame(look) {
                TextButton({ taps++ }) { Text("Page") }
                if (shown) StartScene(first, "Ezer", "Gets things done on a screen of its own", { shown = false })
            }
        }
    }

    private fun after(ms: Long) {
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun picture(name: String) = compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))

    @Test fun aLaterStartOnlyHandsOver() {
        start(first = false)
        after(400)
        assertFalse(shown)
    }

    @Test fun theFirstStartTellsItsStoryAndEnds() {
        start(first = true)
        after(1000)
        assertTrue(shown)
        picture("splash-first-light")
        after(1500)
        assertFalse(shown)
    }

    @Test fun theFirstStartInTheDark() {
        start(first = true, GalleryLook(dark = true))
        after(1000)
        picture("splash-first-dark")
    }

    @Test fun aTapEndsTheStoryAndTheNextOneReachesThePage() {
        start(first = true)
        after(300)
        compose.onNodeWithTag("splash").performTouchInput { click() }
        after(500)
        assertFalse(shown)
        assertEquals(0, taps)
    }
}
