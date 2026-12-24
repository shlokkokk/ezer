package com.shlok.ezer.chat.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.strings.chat

class OperationScreenPaneTest {
    @get:Rule val compose = createComposeRule()

    @Test fun receivesFramesShowsAttentionAndExposesNavigationAndHideControls() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var frame by mutableStateOf<Bitmap?>(null)
        var mode by mutableStateOf(PipMode.Running)
        var navigationRequests = 0
        var closeRequests = 0
        compose.setContent {
            OperationScreenPane(frame, mode, onConversations = { navigationRequests++ }, onClose = { closeRequests++ })
        }
        compose.onNodeWithText(S.chat.screensWaiting).assertExists()
        compose.onNodeWithTag("operation-screen-frame").assertDoesNotExist()
        compose.runOnIdle {
            frame = Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
            mode = PipMode.NeedsYou
        }
        compose.onNodeWithTag("operation-screen-frame").assertExists()
        compose.onNodeWithText(S.taskEngine.screensNeedsYou).assertExists()
        compose.onNodeWithContentDescription(S.chat.menu).performClick()
        compose.onNodeWithContentDescription(S.chat.screensHidePreview).performClick()
        compose.runOnIdle {
            assertEquals(1, navigationRequests)
            assertEquals(1, closeRequests)
        }
    }
}
