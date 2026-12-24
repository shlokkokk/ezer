package com.shlok.ezer.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerIcons
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h640dp-notnight-xhdpi")
class StateCardTest {
    @get:Rule val compose = createComposeRule()
    private val title = "Phone control isn’t set up"

    private fun show(look: GalleryLook, button: String? = "Open settings") = compose.setContent {
        GalleryFrame(look) {
            StateCard(EzerIcons.Exclaim, title, "Set it up so Ezer can use apps on your phone") {
                if (button != null) EzerButton(button, {}, Modifier.testTag("button"), size = ButtonSize.Small)
            }
        }
    }

    private fun words() = compose.onNodeWithText(title, useUnmergedTree = true).getUnclippedBoundsInRoot()
    private fun button() = compose.onNodeWithTag("button").getUnclippedBoundsInRoot()

    @Test fun largeTextPutsTheButtonBelowSoTheWordsKeepTheirWidth() {
        show(GalleryLook(largeText = true))
        assertTrue("words are ${words().width} wide", words().width > 140.dp)
        assertTrue(button().top >= words().bottom)
    }

    @Test fun normalTextKeepsTheButtonBeside() {
        show(GalleryLook())
        assertTrue(button().left >= words().right)
        assertTrue(button().top < words().bottom)
    }

    @Test fun aShortButtonStaysBesideLargeText() {
        show(GalleryLook(largeText = true), "OK")
        assertTrue(button().left >= words().right)
    }

    @Test fun aCardWithoutAButtonGivesTheWordsEverything() {
        show(GalleryLook(largeText = true), null)
        assertTrue("words are ${words().width} wide", words().width > 140.dp)
    }
}
