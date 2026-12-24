package com.shlok.ezer.task.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.run.record.Receipt
import com.shlok.ezer.core.run.record.Receipt.Kind
import com.shlok.ezer.core.run.record.Receipt.Line
import com.shlok.ezer.core.run.record.Receipt.Result
import com.shlok.ezer.core.run.record.Receipt.Undo
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerTheme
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
class ReceiptCardTest {
    @get:Rule val compose = createComposeRule()

    private val site = Place.site("shop.example")
    private val memory = Undo.Memory("m1")
    private val tried = mutableListOf<Undo>()

    private fun show(receipt: Receipt, dark: Boolean = false, there: Set<Undo> = setOf(memory), works: Boolean = true) = compose.setContent {
        GalleryFrame(GalleryLook(dark = dark)) {
            Box(Modifier.testTag("page").width(360.dp).background(EzerTheme.colors.bg).padding(16.dp)) {
                ReceiptCard(receipt, object : ReceiptUndo {
                    override fun can(undo: Undo) = undo in there
                    override fun run(undo: Undo): Boolean { tried += undo; return works }
                })
            }
        }
    }

    private val all = Receipt(listOf(
        Line(Kind.Sent, Result.Done, 1, what = "Send", to = "Pari", place = site),
        Line(Kind.Submitted, Result.Unsure, 2, what = "Apply", place = site),
        Line(Kind.Deleted, Result.Refused, 3, what = "Old photo", place = site),
        Line(Kind.Ordered, Result.Failed, 4, place = site),
        Line(Kind.Remembered, Result.Done, 5, undo = memory, times = 1),
        Line(Kind.Scheduled, Result.Done, 6, undo = Undo.Schedule("gone")),
        Line(Kind.Changed, Result.Done, 7, "write_file", "list.txt", times = 3),
    ), listOf(site, Place.site("mail.example")))

    @Test fun light() { show(all); picture("receipt-light") }

    @Test fun dark() { show(all, dark = true); picture("receipt-dark") }

    @Test fun undoIsOfferedOnlyForWhatIsStillThere() {
        show(all)
        compose.onAllNodesWithTag("receipt-undo").assertCountEquals(1)
        compose.onNodeWithTag("receipt-undo").performClick()
        compose.waitUntil(5_000) { tried.isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("receipt-undo").fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf<Undo>(memory), tried)
        compose.onNodeWithText("Undone").assertIsDisplayed()
    }

    @Test fun aFailedUndoIsSaid() {
        show(all, works = false)
        compose.onNodeWithTag("receipt-undo").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("receipt-undo").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Could not undo. It may be changed or gone already.").assertIsDisplayed()
    }

    @Test fun nothingDoneIsSaidToo() {
        show(Receipt(emptyList(), emptyList()))
        compose.onNodeWithText("Nothing was sent, changed or deleted.").assertIsDisplayed()
    }

    private fun picture(name: String) = compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
}
