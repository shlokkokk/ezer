package com.shlok.ezer.proactive

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProactiveScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()

    @Test fun pageKeepsOnlyDecisions() {
        compose.setContent { EzerTheme { ProactiveScreen(onBack = {}) } }
        compose.onNodeWithTag("proactive-switch").assertIsDisplayed()
        compose.onNodeWithTag("proactive-apps").assertIsDisplayed()
        compose.onNodeWithText("Notification text is sent to the model you chose", substring = true).assertExists()
        compose.onAllNodesWithTag("proactive-details").assertCountEquals(0)
        for (gone in listOf("What Ezer knows", "Details", "Usage", "Tasks can ask about notifications", "Bring today’s messages into tasks automatically", "Sensitive inferences", "Daily token limit for proactive features", "Diagnostics", "Authorized by the Ezer assistant")) {
            compose.onAllNodesWithText(gone).assertCountEquals(0)
        }
    }
}
