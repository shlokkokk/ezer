package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.engine.model.ModelSwitch
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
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
class ModelSwitchNoticeTest {
    @get:Rule val compose = createComposeRule()

    private fun switch(failed: String, next: String) = ModelSwitch(failed, next, ModelError.Server(503))
    private val image = switch("gpt-image-2", "Nano Banana Pro")

    private fun show(look: GalleryLook, all: MutableStateFlow<Map<String, List<ModelSwitch>>>) = compose.setContent {
        GalleryFrame(look) { Box(Modifier.testTag("page").width(360.dp).background(EzerTheme.colors.bg).padding(12.dp)) { ModelSwitchNotice(all, ChatUi(conversationId = "chat")) } }
    }

    @Test
    fun onlyJobsOfThisChatAreShownAndTheNewestFirst() {
        val second = switch("a", "b")
        val ui = ChatUi(conversationId = "chat")
        assertEquals(null, switchIn(mapOf("other" to listOf(image)), ui))
        assertEquals(second, switchIn(mapOf("chat" to listOf(image, second), "other" to listOf(image)), ui))
        assertEquals(null, switchIn(mapOf("other" to listOf(image)), ChatUi()))
    }

    @Test
    fun cancelIsLargeEnoughAndTheNoticeGoesWithTheJob() {
        val all = MutableStateFlow(mapOf("chat" to listOf(image)))
        show(GalleryLook(reduceMotion = true), all)
        compose.onNodeWithText("gpt-image-2 failed", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Trying Nano Banana Pro", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("backup-cancel").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        all.value = emptyMap()
        compose.onNodeWithTag("backup-notice").assertDoesNotExist()
    }

    @Test fun light() = looks("model-switch-light", GalleryLook())

    @Test fun dark() = looks("model-switch-dark", GalleryLook(dark = true))

    @Test fun largeText() = looks("model-switch-large-text", GalleryLook(largeText = true))

    private fun looks(name: String, look: GalleryLook) {
        show(look, MutableStateFlow(mapOf("chat" to listOf(image))))
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }
}
