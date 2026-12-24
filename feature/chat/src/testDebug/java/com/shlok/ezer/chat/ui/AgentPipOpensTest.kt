package com.shlok.ezer.chat.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The small window with Ezer's screen is never there without a picture in it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class AgentPipOpensTest {
    @get:Rule val compose = createComposeRule()

    private val picture = Bitmap.createBitmap(360, 780, Bitmap.Config.ARGB_8888)
    private var pip by mutableStateOf(PipUi(visible = true))
    private var frame by mutableStateOf<Bitmap?>(null)
    private var owner by mutableStateOf("a")

    private fun show() {
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                AgentPip(
                    pip, frame, webContent = false, reduceMotion = true, topInset = 0f, bottomInset = 0f,
                    onExpand = {}, onCollapse = {}, onAttention = {}, owner = owner,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun window() = compose.onNodeWithTag("pip-window")
    private fun image() = compose.onNodeWithTag("pip-frame", useUnmergedTree = true)

    @Test
    fun itWaitsForTheFirstPicture() {
        show()
        window().assertDoesNotExist()
        compose.runOnIdle { frame = picture }
        window().assertIsDisplayed()
        image().assertExists()
    }

    @Test
    fun aShortMomentWithoutAPictureKeepsTheOneBefore() {
        frame = picture
        show()
        compose.runOnIdle { frame = null }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(PICTURE_HOLD_MS / 2)
        image().assertExists()
        compose.runOnIdle { frame = picture }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(PICTURE_HOLD_MS * 2)
        image().assertExists()
    }

    @Test
    fun itGoesAwayWhenThePictureStaysAway() {
        frame = picture
        show()
        compose.runOnIdle { frame = null }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(PICTURE_HOLD_MS + 1_000)
        compose.waitForIdle()
        window().assertDoesNotExist()
    }

    @Test
    fun anotherTaskNeverShowsThePictureOfTheOneBefore() {
        frame = picture
        show()
        compose.runOnUiThread { frame = null; owner = "b" }
        compose.waitForIdle()
        image().assertDoesNotExist()
    }

    @Test
    fun itIsThereWithoutAPictureWhenTheUserHasToAct() {
        pip = PipUi(visible = true, mode = PipMode.NeedsYou)
        show()
        window().assertIsDisplayed()
        compose.onNodeWithTag("pip-no-picture", useUnmergedTree = true).assertExists()
    }
}
