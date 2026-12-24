package com.shlok.ezer.files.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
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
class ChatChooserTest {
    @get:Rule val compose = createComposeRule()

    @Test fun ofThousandsOfChatsOnlyThoseInSightAreMade() {
        val chosen = mutableListOf<String>()
        var closed = 0
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                ChatChooser(List(3000) { "id$it" to "Trip $it" }, null, onNew = { "new" }, onChosen = { chosen += it }, onDismiss = { closed++ })
            }
        }
        val made = compose.onAllNodesWithText("Trip ", substring = true).fetchSemanticsNodes().size
        assertTrue("$made", made in 1..40)
        compose.onNodeWithTag("file-library-chats").performScrollToNode(hasText("Trip 2900"))
        compose.onNodeWithText("Trip 2900").assertIsDisplayed().performClick()
        assertEquals(listOf("id2900") to 1, chosen to closed)
    }
}
