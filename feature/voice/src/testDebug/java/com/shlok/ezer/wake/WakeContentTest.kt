package com.shlok.ezer.wake

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.voice.WakePhrase
import com.shlok.ezer.core.voice.WakeState
import com.shlok.ezer.core.voice.WakeWhen
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h1100dp-notnight-xhdpi")
class WakeContentTest {
    @get:Rule val compose = createComposeRule()

    private val chosen = mutableListOf<WakeWhen>()
    private val phrases = mutableListOf<String?>()
    private var assistant = 0

    private fun show(choice: WakeWhen, state: WakeState, phrase: String = "Hey Ezer", own: Boolean = false) = compose.setContent {
        GalleryFrame(GalleryLook()) {
            Box(Modifier.fillMaxWidth().background(EzerTheme.colors.bg)) { WakeContent(choice, phrase, own, state, { chosen += it }, { phrases += it }, onAssistant = { assistant++ }) }
        }
    }

    @Test fun anyWordsCanBeChosenAndTriedThreeTimes() {
        show(WakeWhen.AppOpen, WakeState.Listening)
        compose.onNodeWithTag("wake-appopen").assertIsSelected()
        compose.onNodeWithTag("wake-test").assertTextContains("Heard 0 of 3 times", substring = true)
        repeat(3) { WakeService.heard.tryEmit(Unit); compose.waitForIdle() }
        compose.onNodeWithTag("wake-test").assertTextContains("Heard 3 of 3 times", substring = true)
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "wake-phrase.png"))
        compose.assertForEveryone()
        compose.onNodeWithTag("wake-text").performTextReplacement("Okay Jarvis")
        assertEquals(listOf<String?>("Okay Jarvis"), phrases)
    }

    @Test fun unlockingIsConfirmedAndNeedsASavedScreenLock() {
        var now by mutableStateOf(WhileLocked.Rest)
        var can by mutableStateOf(CanUnlock.NotReady)
        compose.setContent {
            GalleryFrame(GalleryLook()) { Column(Modifier.background(EzerTheme.colors.bg)) { WakeLocked(now, can) { now = it } } }
        }
        compose.onNodeWithTag("wake-locked-unlock").assertIsNotEnabled()
        compose.onNodeWithTag("wake-locked-wait").performClick()
        assertEquals(WhileLocked.Wait, now)
        picture("wake-locked-wait")
        compose.assertForEveryone()
        can = CanUnlock.Yes
        compose.onNodeWithTag("wake-locked-unlock").performClick()
        assertEquals("nothing before the yes", WhileLocked.Wait, now)
        compose.onNodeWithTag("wake-unlock-yes").performClick()
        assertEquals(WhileLocked.Unlock, now)
        can = CanUnlock.NoLock
        compose.waitForIdle()
        compose.onNodeWithTag("wake-locked-unlock").assertDoesNotExist()
    }

    @Test fun theLockOpensInThePicture() {
        compose.setContent {
            GalleryFrame(GalleryLook(dark = true)) { Column(Modifier.background(EzerTheme.colors.bg)) { WakeLocked(WhileLocked.Unlock, CanUnlock.Yes) {} } }
        }
        picture("wake-locked-unlock")
    }

    private fun picture(name: String) { compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png")) }

    @Test fun aPhraseThatCannotBeHeardIsNotSavedAndTheReasonIsThere() {
        show(WakeWhen.Off, WakeState.Off)
        compose.onNodeWithTag("wake-text").performTextReplacement("Hey 7")
        compose.onNodeWithText(WakeCopy.quality(WakePhrase.Quality.Letters)).assertExists()
        assertTrue(phrases.isEmpty())
        compose.onNodeWithTag("wake-test").assertDoesNotExist()
        compose.onNodeWithTag("wake-always").performScrollTo().performClick()
        assertEquals(listOf(WakeWhen.Always), chosen)
    }

    @Test fun withoutTheAssistantRoleItSaysWhatIsMissing() {
        show(WakeWhen.Always, WakeState.NotAssistant, own = true)
        compose.onNodeWithText(WakeCopy.state(WakeState.NotAssistant)).assertExists()
        compose.onNodeWithTag("wake-assistant").performScrollTo().performClick()
        assertEquals("the way to fix it is right there", 1, assistant)
        compose.onNodeWithTag("wake-test").assertDoesNotExist()
        compose.onNodeWithTag("wake-reset").performScrollTo().performClick()
        assertEquals(listOf<String?>(null), phrases)
    }

    @Test fun threeTakesTeachItAndABadOneStops() {
        val answers = ArrayDeque(listOf(true, false, true, true))
        compose.setContent {
            GalleryFrame(GalleryLook()) { WakeContent(WakeWhen.Always, "Hey Ezer", false, WakeState.Listening, {}, {}, learn = { answers.removeFirst() }) }
        }
        compose.onNodeWithTag("wake-learn").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("wake-learn").assertTextContains("try again", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("wake-learn").assertTextContains("Learned your voice", substring = true)
        assertTrue(answers.isEmpty())
    }

    @Test fun everyStateHasItsOwnWords() = assertEquals(WakeState.entries.size, WakeState.entries.map(WakeCopy::state).toSet().size)
}
