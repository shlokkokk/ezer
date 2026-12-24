package com.shlok.ezer.setup.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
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

    @Test fun largeText() = looks("welcome-large-text", GalleryLook(largeText = true))
}
