package com.shlok.ezer.selfcheck.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import androidx.compose.ui.test.assertTextEquals
import com.shlok.ezer.core.engine.selfcheck.SelfCheckEngineState
import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckOutcome
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.SelfCheck

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class SelfCheckLookTest {
    @get:Rule val compose = createComposeRule()
    private val done = mutableListOf<String>()
    private val stages = listOf("Screen off and phone locked" to CheckOutcome.pass("Virtual display works"), "Virtual display screenshot" to CheckOutcome.fail("The virtual display frame is black", Advice.BlankFrames))

    private fun show(state: SelfCheckEngineState, look: GalleryLook = GalleryLook(), screenOff: List<Pair<String, CheckOutcome>> = emptyList()) = compose.setContent {
        GalleryFrame(look) {
            SelfCheckContent(state, false, { done += "start" }, { done += "cancel" }, { done += "copy" }, { done += "github" }, {}, screenOffContent = {
                if (state.phase != SelfCheckEngineState.Phase.Running) ScreenOffCheck(false, screenOff, true, { done += "off" }, {})
            })
        }
    }

    private fun results(vararg other: Pair<SelfCheck, CheckResult>) = SelfCheck.entries.map { c -> other.toMap()[c] ?: CheckResult(c, CheckStatus.Pass, "ok") }
    private fun half() = SelfCheckEngineState(SelfCheckEngineState.Phase.Running, SelfCheck.entries.mapIndexed { i, c -> CheckResult(c, if (i < 5) CheckStatus.Pass else if (i == 5) CheckStatus.Running else CheckStatus.Pending) })
    private fun broken() = SelfCheckEngineState(SelfCheckEngineState.Phase.Done, results(
        SelfCheck.SCREEN_READING to CheckResult(SelfCheck.SCREEN_READING, CheckStatus.Partial, "", Advice.BlankFrames),
        SelfCheck.STAYS_ALIVE to CheckResult(SelfCheck.STAYS_ALIVE, CheckStatus.Fail, "", Advice.FramesStopped),
    ))

    private fun look(name: String) { compose.waitForIdle(); compose.onRoot().captureRoboImage(File("build/looks/$name.png")) }

    @Test fun before() { show(SelfCheckEngineState()); look("check-1"); compose.assertForEveryone(); compose.onNodeWithTag("selfcheck-start").performClick(); assertEquals(listOf("start"), done) }

    @Test fun during() {
        compose.mainClock.autoAdvance = false
        show(half())
        compose.mainClock.advanceTimeBy(1_500)
        compose.onRoot().captureRoboImage(File("build/looks/check-2.png"))
        compose.onNodeWithTag("selfcheck-verdict").assertTextEquals("Reading the screen")
        compose.onNodeWithText("5 of 12 done").assertExists()
    }

    @Test fun allFine() {
        show(SelfCheckEngineState(SelfCheckEngineState.Phase.Done, results()))
        look("check-3")
        compose.assertForEveryone()
        compose.onNodeWithTag("selfcheck-verdict").assertTextEquals("Everything works")
        compose.onNodeWithTag("selfcheck-passed").performScrollTo().performClick()
        compose.onNodeWithText("App copies").assertExists()
    }

    @Test fun twoThingsWrong() {
        show(broken(), screenOff = stages)
        look("check-4")
        compose.assertForEveryone()
        compose.onNodeWithTag("selfcheck-verdict").assertTextEquals("2 things need a look")
        compose.onNodeWithTag("selfcheck-copy").performScrollTo().performClick()
        assertEquals(listOf("copy"), done)
    }

    @Test fun largeInTheDark() { show(broken(), GalleryLook(dark = true, largeText = true), stages); look("check-5"); compose.assertForEveryone() }

    @Test fun rightToLeft() { show(broken(), GalleryLook(dark = true, rightToLeft = true)); look("check-6"); compose.assertForEveryone() }
}
