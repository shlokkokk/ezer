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
import com.shlok.ezer.voice.wake.LessonHint
import com.shlok.ezer.voice.wake.LessonStep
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

    private var taps = 0
    private var step by mutableStateOf<LessonStep?>(null)
    private var known by mutableStateOf(false)
    private var fine by mutableStateOf(false)

    private fun show(choice: WakeWhen, state: WakeState, phrase: String = "Hey Ezer", own: Boolean = false, dark: Boolean = false, level: Float = 0f) = compose.setContent {
        GalleryFrame(GalleryLook(dark = dark)) {
            Box(Modifier.fillMaxWidth().background(EzerTheme.colors.bg)) {
                WakeContent(
                    choice, phrase, own, state, { chosen += it }, { phrases += it }, onAssistant = { assistant++ },
                    known = known, step = step, level = { level }, onTeach = { taps++ }, shortIsFine = fine, onShortIsFine = { fine = true },
                )
            }
        }
    }

    @Test fun oneTapTeachesAndThePageSaysWhatHappens() {
        show(WakeWhen.Always, WakeState.Listening)
        val stage = compose.onNodeWithTag("wake-stage")
        stage.assertTextContains("three times", substring = true).performClick()
        assertEquals(1, taps)
        picture("wake-phrase")
        compose.assertForEveryone()
        // The shape moves on every frame while it listens, so the clock is turned by hand.
        compose.mainClock.autoAdvance = false
        for ((now, words) in listOf(
            LessonStep.Starting to "One moment",
            LessonStep.Say(0) to "Say “Hey Ezer”",
            LessonStep.Say(1) to "1 of 3",
            LessonStep.Say(2, LessonHint.Different) to "once more",
            LessonStep.Say(1, LessonHint.Noise) to "only a noise",
            LessonStep.Say(0, LessonHint.Louder) to "closer",
            LessonStep.Say(0, LessonHint.TooShort) to "very short",
            LessonStep.Say(0, LessonHint.TooLong) to "only the phrase",
            LessonStep.Say(3) to "One last time",
            LessonStep.Works to "It works",
            LessonStep.NoMic to "not free",
            LessonStep.Nobody to "Tap to try again",
        )) {
            compose.runOnUiThread { step = now }
            // The first frames put the new words in, the next ones finish the motion.
            repeat(3) { compose.waitForIdle(); compose.mainClock.advanceTimeBy(200) }
            compose.waitForIdle()
            stage.assertTextContains(words, substring = true)
        }
        step = null
        known = true
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        stage.assertTextContains("It knows your voice")
        compose.onNodeWithTag("wake-text").performTextReplacement("Okay Jarvis")
        assertEquals(listOf<String?>("Okay Jarvis"), phrases)
    }

    @Test fun theShapeMovesWithTheVoice() {
        step = LessonStep.Say(2)
        compose.mainClock.autoAdvance = false
        show(WakeWhen.Always, WakeState.Listening, dark = true, level = 0.9f)
        compose.mainClock.advanceTimeBy(1_500)
        picture("wake-says")
    }

    @Test fun whenItWorksTheRingIsClosed() {
        step = LessonStep.Works
        show(WakeWhen.Charging, WakeState.Listening)
        compose.waitForIdle()
        picture("wake-works")
    }

    @Test fun theSwitchTurnsItOnForAlwaysAndTheChoicesFollow() {
        show(WakeWhen.Off, WakeState.Off)
        compose.onNodeWithTag("wake-always").assertDoesNotExist()
        compose.onNodeWithTag("wake-switch").performScrollTo().performClick()
        assertEquals(listOf(WakeWhen.Always), chosen)
    }

    @Test fun theHintAboutAShortPhraseCanBeClosed() {
        show(WakeWhen.Charging, WakeState.Listening, phrase = "Jarvis", own = true)
        compose.onNodeWithTag("wake-charging").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("wake-short-ok").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("wake-short-ok").assertDoesNotExist()
        compose.onNodeWithTag("wake-switch").performScrollTo().performClick()
        assertEquals(listOf(WakeWhen.Off), chosen)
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
        compose.onNodeWithText(checkNotNull(WakeCopy.quality(WakePhrase.Quality.Letters))).assertExists()
        assertTrue(phrases.isEmpty())
    }

    @Test fun withoutTheAssistantRoleItSaysWhatIsMissing() {
        show(WakeWhen.Always, WakeState.NotAssistant, own = true)
        compose.onNodeWithText(WakeCopy.state(WakeState.NotAssistant)).assertExists()
        compose.onNodeWithTag("wake-assistant").performScrollTo().performClick()
        assertEquals("the way to fix it is right there", 1, assistant)
        compose.onNodeWithTag("wake-reset").performScrollTo().performClick()
        assertEquals(listOf<String?>(null), phrases)
    }

    @Test fun everyStateHasItsOwnWords() = assertEquals(WakeState.entries.size, WakeState.entries.map(WakeCopy::state).toSet().size)
}
