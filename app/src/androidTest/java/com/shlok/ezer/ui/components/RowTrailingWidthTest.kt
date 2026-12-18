package com.shlok.ezer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RowTrailingWidthTest {
    @get:Rule val compose = createComposeRule()

    private val value = "0.1.62 available"

    private fun row(title: String) {
        compose.setContent {
            EzerTheme {
                Column(Modifier.width(360.dp)) {
                    ListRow(null, title, modifier = Modifier.testTag("row")) {
                        RowValue(value, modifier = Modifier.testTag("value"))
                        RowChevron()
                    }
                    Text(value, Modifier.testTag("ruler"), style = EzerType.Value, maxLines = 1)
                }
            }
        }
    }

    private fun width(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { (it.right - it.left).value }

    @Test
    fun shortTitleLeavesTheValueAllTheRoomItNeeds() {
        row("About Ezer")
        assertEquals("\"$value\" must not be truncated at all", width("ruler"), width("value"), 1f)
    }

    @Test
    fun longTitleAndLongValueEachGiveWay() {
        val title = "This is a very very long setting title that does not fit on one line"
        row(title)
        val rowWidth = width("row")
        val titleWidth = compose.onNodeWithText(title).getUnclippedBoundsInRoot().let { (it.right - it.left).value }
        assertTrue("value must not take more than half the row: ${width("value")} / $rowWidth", width("value") <= rowWidth * 0.52f)
        assertTrue("title must not be squeezed out: $titleWidth / $rowWidth", titleWidth >= rowWidth * 0.4f)
    }
}
