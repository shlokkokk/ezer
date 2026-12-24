package com.shlok.ezer.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Answers that are much longer or wider than the screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class LongContentTest {
    @get:Rule val compose = createComposeRule()

    private val table = "| " + (1..12).joinToString(" | ") { "Column $it" } + " |\n" + "|---".repeat(12) + "|\n" +
        (1..3).joinToString("\n") { r -> "| " + (1..12).joinToString(" | ") { "cell $r-$it" } + " |" }

    private fun show(markdown: String, look: GalleryLook = GalleryLook()) = compose.setContent {
        GalleryFrame(look) {
            LazyColumn(Modifier.testTag("list")) {
                item { Box(Modifier.testTag("answer").fillMaxWidth()) { MarkdownText(markdown, EzerType.Body) } }
            }
        }
    }

    private fun cell(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)

    @Test
    fun aWideTableScrollsInsideTheAnswer() {
        show(table)
        assertTrue(compose.onNodeWithTag("answer").getUnclippedBoundsInRoot().width <= 360.dp)
        cell("Column 1").assertIsDisplayed()
        repeat(6) { compose.onNodeWithTag("answer").performTouchInput { swipeLeft() } }
        cell("Column 12").assertIsDisplayed()
        cell("cell 3-12").assertIsDisplayed()
    }

    @Test
    fun aWideTableStartsWithItsFirstColumnRightToLeftToo() {
        show(table, GalleryLook(rightToLeft = true))
        cell("Column 1").assertIsDisplayed()
        assertTrue(cell("Column 1").getUnclippedBoundsInRoot().left > cell("Column 2").getUnclippedBoundsInRoot().left)
        repeat(6) { compose.onNodeWithTag("answer").performTouchInput { swipeRight() } }
        cell("Column 12").assertIsDisplayed()
    }

    @Test
    fun aLongCodeBlockIsDrawnAndCopiedWhole() {
        val code = (1..500).joinToString("\n") { "val line$it = \"${"x".repeat(it % 90)}\"" }
        show("Here it is:\n\n```kotlin\n$code\n```")
        assertTrue(compose.onNodeWithTag("answer").getUnclippedBoundsInRoot().let { it.width <= 360.dp && it.bottom - it.top > 5_000.dp })
        compose.onNodeWithTag("code-block-copy").performClick()
        val copied = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals(code, copied?.getItemAt(0)?.text.toString())
    }
}
