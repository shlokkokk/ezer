package com.shlok.ezer.chat.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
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
class TrustOfferTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bothAnswersAreThereAndNamed() {
        val said = mutableListOf<String>()
        compose.setContent { GalleryFrame(GalleryLook()) { TrustOffer("Nora", "Chat", 3, { said += "stop" }, { said += "keep" }) } }
        compose.onNodeWithText("You said yes to Nora in Chat 3 times. Stop asking?").assertExists()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "trust-offer.png"))
        compose.assertForEveryone()
        compose.onNodeWithTag("trust-stop").performClick()
        compose.onNodeWithTag("trust-keep").performClick()
        assertEquals(listOf("stop", "keep"), said)
    }
}
