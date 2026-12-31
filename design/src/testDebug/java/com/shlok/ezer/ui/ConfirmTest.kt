package com.shlok.ezer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.ConfirmDialog
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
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
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class ConfirmTest {
    @get:Rule val compose = createComposeRule()

    private val delete = Question("Delete “Weekly report”?", "The skill and its earlier versions will be removed from this phone. This cannot be undone.", "Delete")
    private var done = 0

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()

    @Test fun nothingHappensUntilTheAnswerIsYes() {
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                val ask = rememberAsk()
                TextButton({ ask(delete) { done++ } }) { Text("Remove it") }
            }
        }
        compose.onNodeWithText("Remove it").performClick()
        tap("confirm-no")
        compose.onNodeWithTag("confirm-dialog").assertDoesNotExist()
        assertEquals(0, done)
        compose.onNodeWithText("Remove it").performClick()
        tap("confirm-yes")
        compose.onNodeWithTag("confirm-dialog").assertDoesNotExist()
        assertEquals(1, done)
    }

    @Test fun aSheetGivesWayToItsQuestion() {
        var open by mutableStateOf(true)
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                if (open) ActionSheet("Weekly report", listOf(SheetAction("Delete", destructive = true, question = delete) { done++ }), onDismiss = { open = false })
            }
        }
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertEquals(0, done)
        tap("confirm-yes")
        assertEquals(1, done)
        assertEquals(false, open)
    }

    @Test fun anEditorOnlyAsksWhenSomethingWasChanged() {
        var dirty by mutableStateOf(false)
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                val leave = rememberLeave(dirty) { done++ }
                TextButton(leave) { Text("Close") }
            }
        }
        compose.onNodeWithText("Close").performClick()
        assertEquals(1, done)
        dirty = true
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Keep editing").performClick()
        assertEquals(1, done)
        compose.onNodeWithText("Close").performClick()
        tap("discard-yes")
        assertEquals(2, done)
    }

    @Test fun aLongNameIsCutBetweenSigns() {
        assertEquals("one two", " one\n  two ".named())
        assertEquals("😀😀…", "😀😀😀".named(2))
    }

    /** A label too long for its half: one below the other, equally high, the action first. */
    @Test fun aLongLabelGetsTheWholeWidth() {
        val import = Question("Overwrite matching files?", "Importing replaces local files that are also in the backup, including entire preference files.", "Import and overwrite")
        compose.setContent { GalleryFrame(GalleryLook(dark = true)) { Box(Modifier.fillMaxSize()) { ConfirmDialog(import, {}, {}) } } }
        val yes = compose.onNodeWithTag("confirm-yes").getBoundsInRoot()
        val no = compose.onNodeWithTag("confirm-no").getBoundsInRoot()
        assertEquals(no.height, yes.height)
        assertEquals(no.width, yes.width)
        assertTrue(yes.bottom < no.top)
        compose.onNode(isDialog()).captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "confirm-long.png"))
    }

    @Test fun light() = picture("confirm-light", GalleryLook())

    @Test fun dark() = picture("confirm-dark", GalleryLook(dark = true))

    private fun picture(name: String, look: GalleryLook) {
        compose.setContent { GalleryFrame(look) { Box(Modifier.fillMaxSize()) { ConfirmDialog(delete, {}, {}) } } }
        compose.onNode(isDialog()).captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }
}
