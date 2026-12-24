package com.shlok.ezer.memory.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class SkillChangeCardTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everyLineCanBeReadBeforeItIsUsed() {
        val done = mutableListOf<String>()
        val lines = SkillsUi.changedLines((1..14).joinToString("\n") { "$it. Old step $it" }, (1..14).joinToString("\n") { if (it < 9) "$it. Old step $it" else "$it. New step $it" })
        compose.setContent { GalleryFrame(GalleryLook()) { SkillChangeCard(SkillChange("r", "Send a chat message", lines + lines.map { "$it, once more" }), { done += "use" }, { done += "keep" }) } }
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "skill-change.png"))
        compose.assertForEveryone()
        compose.onNodeWithText("Show all 24 lines").performClick()
        compose.onNodeWithText("Old: 14. Old step 14, once more").assertExists()
        compose.onNodeWithTag("skill-change-use").performClick()
        compose.onNodeWithTag("skill-change-keep").performClick()
        assertEquals(listOf("use", "keep"), done)
    }
}
