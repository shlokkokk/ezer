package com.shlok.ezer.chat.ui

import com.shlok.ezer.EnglishUi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.contracts.QueuedFollowUp
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatFollowUpTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun trayShowsMessagesWithoutAGuideArrow() {
        compose.setContent {
            EzerTheme {
                FollowUpTray(
                    listOf(QueuedFollowUp("a", "c", "Next one"), QueuedFollowUp("b", "c", "One after that")),
                    active = true, onEdit = {}, onCancel = {}, onStartNow = {},
                )
            }
        }
        compose.onNodeWithText("Next one").assertIsDisplayed()
        compose.onNodeWithText("One after that").assertIsDisplayed()
        compose.onNodeWithTag("follow-up-tray").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag("follow-up-steer").fetchSemanticsNodes().size)
    }

    @Test fun longPressingAMessageOpensItsActions() {
        val actions = mutableListOf<String>()
        compose.setContent {
            EzerTheme {
                FollowUpTray(
                    listOf(QueuedFollowUp("a", "c", "Next one")), active = true,
                    onEdit = {}, onCancel = {}, onStartNow = {}, onActions = { actions += "actions:${it.id}" },
                )
            }
        }
        compose.onNodeWithTag("follow-up-bubble").performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(listOf("actions:a"), actions) }
    }

    @Test fun idleTrayStartsTheFirstQueuedTask() {
        val actions = mutableListOf<String>()
        compose.setContent {
            EzerTheme {
                FollowUpTray(
                    listOf(QueuedFollowUp("a", "c", "Next one"), QueuedFollowUp("b", "c", "One after that")),
                    active = false, onEdit = {}, onCancel = {}, onStartNow = { actions += "start" },
                )
            }
        }
        compose.onNodeWithText("Queued · 2", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Start now").performClick()
        compose.runOnIdle { assertEquals(listOf("start"), actions) }
    }
}
