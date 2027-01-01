package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.voice.VoicePlayback
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class ReadingAloudTest {
    @get:Rule val compose = createComposeRule()

    private val now = ReadingAloud.Now("k", "**Rain** is likely in the evening, so take an umbrella with you when you leave the office.")

    @Test
    fun anAnswerIsReadingUntilItsLastWord() = runTest {
        val playback = MutableStateFlow<VoicePlayback>(VoicePlayback.Idle)
        val failures = mutableListOf<String>()
        val reader = ReadingAloud(backgroundScope, playback) { playback.value = VoicePlayback.Idle }
        reader.start("a", "one", { failures += it.message.orEmpty() }) { playback.value = VoicePlayback.Loading }
        runCurrent()
        assertEquals("a", reader.now.value?.key)
        playback.value = VoicePlayback.Playing
        runCurrent()
        assertEquals("a", reader.now.value?.key)
        playback.value = VoicePlayback.Idle
        runCurrent()
        assertEquals(null, reader.now.value)

        reader.start("b", "two", { failures += it.message.orEmpty() }) { playback.value = VoicePlayback.Playing }
        runCurrent()
        playback.value = VoicePlayback.Error("broken")
        runCurrent()
        assertEquals(listOf("broken"), failures)
        assertEquals(null, reader.now.value)
    }

    @Test
    fun aSecondAnswerTakesOverAndStopEndsIt() = runTest {
        val playback = MutableStateFlow<VoicePlayback>(VoicePlayback.Idle)
        var stops = 0
        val reader = ReadingAloud(backgroundScope, playback) { stops++ }
        val fail = { e: Exception -> throw AssertionError(e) }
        reader.start("a", "one", fail) { awaitCancellation() }
        runCurrent()
        reader.start("b", "two", fail) { awaitCancellation() }
        runCurrent()
        assertEquals("b", reader.now.value?.key)
        reader.stop()
        runCurrent()
        assertEquals(null, reader.now.value)
        assertEquals(1, stops)
    }

    @Test
    fun stopIsLargeEnough() {
        var stops = 0
        bar(GalleryLook(reduceMotion = true), loading = false) { stops++ }
        compose.onNodeWithTag("reading-stop").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        assertEquals(1, stops)
    }

    @Test fun light() = looks("reading-bar-light", GalleryLook())

    @Test fun dark() = looks("reading-bar-dark", GalleryLook(dark = true), loading = true)

    @Test fun largeText() = looks("reading-bar-large-text", GalleryLook(largeText = true))

    @Test
    fun menu() {
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                Box(Modifier.size(360.dp, 640.dp).background(EzerTheme.colors.bg)) {
                    val target = MessageTarget("k", QuoteMessage.From.Ezer, "Rain is likely in the evening.", Rect(24f, 200f, 600f, 280f)) {
                        androidx.compose.material3.Text("Rain is likely in the evening.", color = EzerTheme.colors.ink)
                    }
                    MessageMenu(target, { 1f }, {}, {}, {}, {}, onReadAloud = {})
                }
            }
        }
        compose.onNodeWithTag("message-menu-read").assertExists()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "reading-menu.png"))
    }

    private fun bar(look: GalleryLook, loading: Boolean, onStop: () -> Unit = {}) = compose.setContent {
        GalleryFrame(look) { Box(Modifier.testTag("page").width(360.dp).background(EzerTheme.colors.bg).padding(12.dp)) { ReadingBar(now, loading, onStop) } }
    }

    private fun looks(name: String, look: GalleryLook, loading: Boolean = false) {
        bar(look, loading)
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }
}
