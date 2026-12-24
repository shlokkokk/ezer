package com.shlok.ezer.about.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.shlok.ezer.about.UpdateState
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The way to the full log has to work when nothing else does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w384dp-h832dp-night-xxhdpi")
class AboutTapsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(diagnostics: String) {
        compose.setContent {
            GalleryFrame(GalleryLook(dark = true)) {
                com.shlok.ezer.ui.components.NavSlide(Unit, depth = { 0 }) { AboutScreen("0.1.67", "abc1234", true, UpdateState(), "issue://", onCheck = {}, onOpenUrl = {}, onOpenLicense = {}, onBack = {}, diagnostics = { diagnostics }) }
            }
        }
    }

    private fun logIsThere() {
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("diagnostics-log").assertIsEnabled() }.isSuccess }
        compose.onNodeWithTag("diagnostics-log").assertIsDisplayed()
    }

    @Test fun theFullLogIsOneTapAway() {
        show("Ezer 0.1.67\nAndroid 17")
        compose.onNodeWithTag("about-log").performScrollTo().performClick()
        logIsThere()
    }

    @Test fun copyDiagnosticsOpensIt() {
        show("Ezer 0.1.67\nAndroid 17")
        compose.onNodeWithText("Send feedback").performScrollTo().performClick()
        compose.onNodeWithText("Copy diagnostics").performClick()
        logIsThere()
    }

    /** One line of a log can be as long as an answer of a server. */
    @Test fun aVeryLongLineIsShownToo() {
        show("Ezer 0.1.67\n" + "x".repeat(60_000) + "\nlast")
        compose.onNodeWithTag("about-log").performScrollTo().performClick()
        logIsThere()
    }
}
