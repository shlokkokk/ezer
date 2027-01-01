package com.shlok.ezer.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsProperties
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.assistant.ui.AssistantPanel
import com.shlok.ezer.assistant.ui.PanelMic
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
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
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-notnight-xhdpi")
class AssistantPanelTest {
    @get:Rule val compose = createComposeRule()

    private val done = mutableListOf<String>()
    private val ui = AssistantUi()
    private var mic by mutableStateOf(PanelMic.Off)

    private fun show(look: GalleryLook = GalleryLook(dark = true), heard: String = "", level: Float = 0f) = compose.setContent {
        GalleryFrame(look) {
            AssistantPanel(
                ui, mic, heard, { level }, sendsInMs = 2_500, { done += "send" }, { done += "close" }, { done += "tap" }, { done += "hold" }, { done += "let go" },
                {}, { done += "open" }, {},
            )
        }
    }
    private fun says(words: String) = compose.onNodeWithTag("assistant-mic").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, words))
    private fun picture(name: String) { compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png")) }

    @Test fun onIsBlueAndMovesWithTheVoice() {
        compose.mainClock.autoAdvance = false
        mic = PanelMic.On
        ui.woken = 1
        show(level = 0.8f)
        compose.mainClock.advanceTimeBy(1_500)
        says("Microphone is on")
        picture("panel-on")
    }

    @Test fun offIsGreyAndCrossedOut() {
        show()
        says("Microphone is off")
        picture("panel-off")
        compose.assertForEveryone()
    }

    @Test fun beforeTheWordsGoOutARingRunsEmpty() {
        compose.mainClock.autoAdvance = false
        mic = PanelMic.Sending
        ui.draft = "Send hello to Sam"
        show(GalleryLook())
        compose.mainClock.advanceTimeBy(900)
        says("Sending")
        compose.onNodeWithTag("assistant-send").assertDoesNotExist()
        picture("panel-sending")
    }

    @Test fun whatIsHeardIsReadWhileItIsSaid() {
        compose.mainClock.autoAdvance = false
        mic = PanelMic.On
        show(heard = "Send hello to")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Send hello to").assertExists()
    }

    @Test fun aLongPressTurnsItOffAndNeverSends() {
        compose.mainClock.autoAdvance = false
        mic = PanelMic.On
        show()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("assistant-mic").performTouchInput { longClick(durationMillis = 900) }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("tap"), done)
    }

    @Test fun aMicrophoneThatIsOffCanBeTappedOrHeld() {
        show()
        compose.onNodeWithTag("assistant-mic").performClick()
        compose.onNodeWithTag("assistant-mic").performTouchInput { longClick(durationMillis = 900) }
        compose.waitForIdle()
        assertEquals(listOf("tap", "hold", "let go"), done)
    }

    @Test fun itFitsWithLargeTextAndRightToLeft() {
        ui.draft = "Send hello to Sam and ask when the train leaves tomorrow"
        show(GalleryLook(largeText = true, rightToLeft = true))
        compose.assertForEveryone()
        compose.onNodeWithTag("assistant-input").assertTextContains("Sam", substring = true)
        compose.onNodeWithTag("assistant-send").performClick()
        assertEquals(listOf("send"), done)
        picture("panel-large")
    }
}
