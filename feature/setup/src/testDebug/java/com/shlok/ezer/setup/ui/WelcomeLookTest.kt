package com.shlok.ezer.setup.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.strings.setup
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.assertForEveryone
import com.shlok.ezer.ui.gallery.GalleryLook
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
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h760dp-notnight-xhdpi")
class WelcomeLookTest {
    @get:Rule val compose = createComposeRule()
    private var starts = 0

    private fun looks(name: String, look: GalleryLook) {
        compose.setContent { GalleryFrame(look) { WelcomeScreen { starts++ } } }
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
        compose.assertForEveryone()
        // However large the text is, the way on stays in sight.
        compose.onNodeWithTag("welcome-start").assertIsDisplayed().performClick()
        assertEquals(1, starts)
    }

    @Test fun light() = looks("welcome-light", GalleryLook())

    @Test fun dark() = looks("welcome-dark", GalleryLook(dark = true))

    /** As it is in the app, on a phone of usual height: with the field for the name nothing is cut off. */
    @Test fun withTheName() {
        val dir = java.nio.file.Files.createTempDirectory("names").toFile()
        compose.setContent { GalleryFrame(GalleryLook(dark = true, reduceMotion = true)) { WelcomeScreen(com.shlok.ezer.settings.PersonaStore(dir)) {} } }
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "welcome-name.png"))
        compose.onNodeWithTag("welcome-name").assertIsDisplayed()
        compose.onNodeWithText(com.shlok.ezer.strings.S.setup.welcomeStepPhone).assertIsDisplayed()
    }

    @Test fun largeText() = looks("welcome-large-text", GalleryLook(largeText = true))

    @Test fun smallPhoneRightToLeft() = looks("welcome-dark-rtl", GalleryLook(dark = true, rightToLeft = true))

    @Test fun withoutMotionAllIsThere() = looks("welcome-still", GalleryLook(reduceMotion = true))

    /** The request is played: typed, the three screens at work, and all of them done. */
    @Test fun theRequestPlays() {
        compose.mainClock.autoAdvance = false
        compose.setContent { GalleryFrame(GalleryLook()) { WelcomeScreen {} } }
        val at = listOf(1_000, 2_500, 4_000, 4_800, 6_900, 9_900, 12_600)
        var now = 0
        at.forEachIndexed { i, ms ->
            compose.mainClock.advanceTimeBy((ms - now).toLong())
            now = ms
            compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "welcome-play-$i.png"))
        }
    }
}
