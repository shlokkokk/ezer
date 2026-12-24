package com.shlok.ezer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerIcons
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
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
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-notnight-xhdpi")
class LoadedContentTest {
    @get:Rule val compose = createComposeRule()
    private var key by mutableStateOf(0)
    private var answer = CompletableDeferred<String>()
    private var loaded: Loaded<String>? = null

    private fun show() = compose.setContent {
        GalleryFrame(GalleryLook()) { LoadedContent(rememberLoaded(key) { answer.await() }.also { loaded = it }) { Text(it) } }
    }

    private fun until(check: () -> Boolean) = compose.waitUntil(5_000) { compose.waitForIdle(); check() }

    @Test
    fun aFailedReadSaysSoAndCanBeTriedAgain() {
        show()
        compose.onNodeWithText("Loading").assertExists()
        answer.completeExceptionally(IOException("disk"))
        until { loaded?.failed == true }
        answer = CompletableDeferred("Three chats")
        compose.onNodeWithText("Retry").performClick()
        until { loaded?.value != null }
        compose.onNodeWithText("Three chats").assertExists()
    }

    @Test
    fun theOldContentStaysWhileItIsReadAgain() {
        answer.complete("Old")
        show()
        until { loaded?.value == "Old" }
        answer = CompletableDeferred()
        key++
        compose.waitForIdle()
        compose.onNodeWithText("Old").assertExists()
        answer.complete("New")
        until { loaded?.value == "New" }
        compose.onNodeWithText("Old").assertDoesNotExist()
    }

    @Test
    fun aFastReadShowsNoLoader() {
        compose.mainClock.autoAdvance = false
        compose.setContent { GalleryFrame(GalleryLook()) { LoadingNote(modifier = Modifier.testTag("loader")) } }
        fun colors() = compose.onNodeWithTag("loader").captureToImage().let { image ->
            IntArray(image.width * image.height).also { image.readPixels(it) }.toSet().size
        }
        compose.mainClock.advanceTimeBy(LOADER_DELAY_MS - 50)
        assertEquals("nothing is drawn yet", 1, colors())
        compose.mainClock.advanceTimeBy(100)
        assertTrue(colors() > 1)
    }

    @Test
    fun howTheyLook() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                Column(Modifier.testTag("sheet")) {
                    LoadingNote()
                    EmptyNote("No scheduled tasks yet.", icon = EzerIcons.Clock)
                    ErrorNote("This could not be read. Try again, and restart Ezer if it stays like this.", onRetry = {})
                }
            }
        }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("sheet").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "list-states.png"))
    }
}
