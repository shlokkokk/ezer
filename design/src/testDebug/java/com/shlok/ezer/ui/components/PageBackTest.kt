package com.shlok.ezer.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import androidx.activity.ComponentActivity
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The back swipe, held and let go. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-notnight-xhdpi")
class PageBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var stack by mutableStateOf(listOf("Settings", "Voice and calls"))
    private var refuses = false
    private var sheet by mutableStateOf(false)
    private val backs get() = compose.activity.onBackPressedDispatcher

    private fun show(look: GalleryLook = GalleryLook()) {
        compose.setContent {
            GalleryFrame(look) {
                Box(Modifier.fillMaxSize().background(EzerTheme.colors.bg)) {
                    NavSlide(
                        stack, depth = { it.size }, states = rememberPageStates(), pageKey = { it.last() },
                        back = if (stack.size > 1) PageBack(stack.dropLast(1)) { if (!refuses) stack = stack.dropLast(1) } else null,
                    ) { pages ->
                        Box(Modifier.testTag(pages.last())) {
                            BackHandler(sheet) { sheet = false }
                            SubPage(pages.last(), onBack = {}) {
                                GroupCard { repeat(7) { ListRow(EzerIcons.Cube, "${pages.last()} ${it + 1}", first = it == 0, onClick = {}) { RowChevron() } } }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun event(progress: Float) = BackEventCompat(0f, 300f, progress, BackEventCompat.EDGE_LEFT)

    private fun pull(progress: Float) {
        compose.runOnUiThread { backs.dispatchOnBackStarted(event(0f)) }
        compose.waitForIdle()
        for (step in 1..4) {
            compose.runOnUiThread { backs.dispatchOnBackProgressed(event(progress * step / 4)) }
            compose.waitForIdle()
        }
    }

    private fun shows(page: String) {
        compose.waitForIdle()
        for (name in listOf("Settings", "Voice and calls")) {
            if (name == page) compose.onNodeWithTag(name).assertExists() else compose.onNodeWithTag(name).assertDoesNotExist()
        }
    }

    @Test
    fun thePageBeforeShowsWhileTheFingerStillPulls() {
        show()
        pull(1f)
        compose.onNodeWithTag("Settings").assertExists()
        compose.onNodeWithTag("Voice and calls").assertExists()
        assertEquals("nothing is closed yet", 2, stack.size)
        compose.onNodeWithText("Voice and calls 7").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "back-swipe.png"))
        compose.runOnUiThread { backs.onBackPressed() }
        shows("Settings")
        assertEquals(1, stack.size)
    }

    /** From the second time back on, the page below was drawn over the one under the finger, and both could be read at once. */
    @Test
    fun thePageUnderTheFingerStaysAboveAlsoTheSecondTime() {
        show()
        fun held(): ByteArray = java.io.ByteArrayOutputStream().also { out ->
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        }.toByteArray()
        pull(1f)
        val first = held()
        compose.runOnUiThread { backs.dispatchOnBackCancelled() }
        shows("Voice and calls")

        compose.runOnUiThread { stack = stack + "Deeper" }
        compose.waitForIdle()
        compose.runOnUiThread { backs.onBackPressed() }
        shows("Voice and calls")
        pull(1f)
        org.junit.Assert.assertArrayEquals(first, held())
    }

    @Test
    fun movingTheFingerBackKeepsThePage() {
        show()
        pull(0.7f)
        compose.runOnUiThread { backs.dispatchOnBackCancelled() }
        shows("Voice and calls")
        assertEquals(2, stack.size)
        pull(0.5f)
        compose.runOnUiThread { backs.onBackPressed() }
        shows("Settings")
    }

    @Test
    fun aPageThatRefusesToCloseComesBack() {
        refuses = true
        show()
        pull(0.7f)
        compose.runOnUiThread { backs.onBackPressed() }
        shows("Voice and calls")
    }

    @Test
    fun whatIsOpenOnThePageClosesFirst() {
        show()
        sheet = true
        compose.waitForIdle()
        compose.runOnUiThread { backs.onBackPressed() }
        shows("Voice and calls")
        assertEquals(false, sheet)
        compose.runOnUiThread { backs.onBackPressed() }
        shows("Settings")
    }

    @Test
    fun reducedMotionWaitsForTheFingerAndThenSwitches() {
        show(GalleryLook(reduceMotion = true))
        pull(0.7f)
        shows("Voice and calls")
        compose.runOnUiThread { backs.onBackPressed() }
        shows("Settings")
    }

    @Test
    fun theBackButtonWithoutASwipeWorks() {
        show()
        compose.runOnUiThread { backs.onBackPressed() }
        shows("Settings")
        compose.onNodeWithText("Settings 1").assertExists()
    }

    @Test
    fun aPageIsBuiltBeforeItStartsToMove() {
        stack = listOf("Settings")
        show()
        compose.mainClock.autoAdvance = false
        stack = listOf("Settings", "Voice and calls")
        val places = List(40) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithTag("Voice and calls").fetchSemanticsNodes().firstOrNull()?.positionInRoot?.x
        }.filterNotNull()
        assertTrue("it is there and waits: ${places.take(4)}", places.size > 4 && places[0] > 0f && places[0] == places[1])
        assertTrue("then it moves in steps: $places", places.distinct().size > 6)
        assertEquals(0f, places.last(), 0.5f)
    }

    @Test
    fun goingElsewhereWhileAPageIsBuiltEndsOnTheRightPage() {
        stack = listOf("Settings")
        show()
        compose.mainClock.autoAdvance = false
        stack = listOf("Settings", "Voice and calls")
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        stack = listOf("Settings")
        compose.mainClock.autoAdvance = true
        shows("Settings")
    }
}
