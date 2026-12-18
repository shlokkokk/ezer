package com.shlok.ezer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.ui.components.EzerNoticeDialog
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EzerDialogTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()

    @Test
    fun noticeRendersMarkdownAndKeepsDismissAction() {
        var dismissed by mutableStateOf(false)
        compose.setContent {
            EzerTheme {
                if (!dismissed) EzerNoticeDialog("Done **organizing**\n\n- First item\n- Second item", onDismiss = { dismissed = true })
            }
        }
        compose.onNodeWithText("Done organizing").assertIsDisplayed()
        compose.onNodeWithText("First item").assertIsDisplayed()
        compose.onNodeWithText("Second item").assertIsDisplayed()
        compose.onNodeWithText("Done **organizing**").assertDoesNotExist()
        compose.onNodeWithText("Got it").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
        compose.onNodeWithText("Done organizing").assertDoesNotExist()
    }
}
