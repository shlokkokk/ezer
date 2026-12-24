package com.shlok.ezer.chat.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Stop stands beside the text box from the first moment of a task to its end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class ComposerStopTest {
    @get:Rule val compose = createComposeRule()

    @Test fun stopIsThereUntilTheTaskEnds() {
        var mode by mutableStateOf(ComposerMode.Busy)
        var text by mutableStateOf("")
        var stops = 0
        compose.setContent { GalleryFrame(GalleryLook()) { Composer(Modifier, text, { text = it }, mode, false, {}, { stops++ }) } }
        fun stop() = compose.onNodeWithTag("composer-stop").performClick()
        stop()
        text = "Also ask Sam"
        stop()
        compose.onNodeWithTag("composer-send").assertExists()
        mode = ComposerMode.Answer
        stop()
        text = ""
        stop()
        assertEquals(4, stops)
        mode = ComposerMode.Idle
        compose.onAllNodesWithTag("composer-stop").assertCountEquals(0)
    }
}
