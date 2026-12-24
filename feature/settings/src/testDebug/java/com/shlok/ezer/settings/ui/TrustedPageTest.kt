package com.shlok.ezer.settings.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.safety.gate.EarnedTrust
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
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
class TrustedPageTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 5, 4)
    private val until = today.plusDays(90).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val pari = EarnedTrust.Entry("com.chat", "Pari", until = until)

    @Test fun everybodyIsListedAndEndsOnlyAfterAYes() {
        val gone = mutableListOf<String>()
        compose.setContent { GalleryFrame(GalleryLook()) { TrustedPage(listOf(pari, pari.copy(to = "Sam Work")), {}, { gone += it.to }, today) { "Chat" } } }
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "trusted.png"))
        compose.assertForEveryone()
        compose.onNodeWithTag("trusted-forget-1").performClick()
        assertTrue(gone.isEmpty())
        compose.onNodeWithText("Ask again").performClick()
        assertEquals(listOf("Sam Work"), gone)
    }

    @Test fun anEmptyListSaysHowSomebodyGetsOnIt() {
        compose.setContent { GalleryFrame(GalleryLook()) { TrustedPage(emptyList(), {}, {}, today) { it } } }
        compose.onNodeWithTag("trusted-empty").assertExists()
    }
}
