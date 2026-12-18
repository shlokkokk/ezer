package com.shlok.ezer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.browser.PageAskMode
import com.shlok.ezer.browser.UserBrowser
import com.shlok.ezer.capsule.CapsuleModel
import com.shlok.ezer.capsule.CapsuleRun
import com.shlok.ezer.capsule.ChatThread
import com.shlok.ezer.capsule.ThreadItem
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.task.TaskGate
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.shlok.ezer.browser.ui.PageAskBar
import com.shlok.ezer.browser.ui.PageAskCopy
import com.shlok.ezer.browser.ui.PageAskOverlay
import com.shlok.ezer.browser.ui.PageChat
import com.shlok.ezer.chat.ui.ConversationRowContent
import com.shlok.ezer.chat.ui.DrawerConversation

@RunWith(AndroidJUnit4::class)
class PageAskTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var chat: PageChat
    private val model = CapsuleModel()

    private fun card(state: TaskState) = model.cardRunOf(CapsuleRun("run-1", "conv-1", state, goal = "Pick the best rated one", onScreen = true))
    private val thread = ChatThread(listOf(ThreadItem.User("u0", "Pick the best rated one"), ThreadItem.Answer("a0", "OK, let me look at this page first.")))

    private fun start() {
        compose.setContent {
            EzerTheme {
                val scope = rememberCoroutineScope()
                chat = remember { PageChat(ctx, UserBrowser.of(ctx), scope) }
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { PageAskOverlay(chat, site = "shop.example.com", pageTitle = "Noise cancelling headphones search results") }
                    if (chat.mode == PageAskMode.Bar) PageAskBar(chat)
                }
            }
        }
    }

    @Test
    fun barThenPanelThenPausedCard() {
        start()
        compose.onNodeWithTag("page-ask-bar").assertIsDisplayed()
        compose.onNodeWithText(PageAskCopy.HINT).assertIsDisplayed()

        compose.runOnIdle {
            chat.show("conv-1", card(TaskState.Running(2, "", reason = "Tapping \"Add to cart\"")), thread)
            chat.open = true
        }
        compose.onNodeWithTag("page-panel").assertIsDisplayed()
        compose.onNodeWithTag("page-glow").assertExists()
        compose.onNodeWithText(PageAskCopy.FROM_PAGE, substring = true).assertIsDisplayed()
        compose.onNodeWithTag("page-panel-open-chat").assertIsDisplayed()
        compose.onNodeWithText("OK, let me look at this page first.").assertIsDisplayed()
        compose.onNodeWithTag("capsule-stop").assertIsDisplayed()

        compose.runOnIdle { chat.show("conv-1", card(TaskState.Held(TaskGate.paused(TaskGate.USER_ON_PAGE))), thread) }
        compose.onNodeWithTag("page-card").assertIsDisplayed()
        compose.onNodeWithTag("page-paused-banner").assertIsDisplayed()
        compose.onNodeWithTag("page-card-resume").assertIsDisplayed()
        compose.onNodeWithTag("page-glow").assertDoesNotExist()
        compose.onNodeWithTag("page-panel").assertDoesNotExist()
        compose.runOnIdle { assertEquals(PageAskMode.Card, chat.mode) }

        compose.onNodeWithTag("page-card").performClick()
        compose.onNodeWithTag("page-panel").assertIsDisplayed()
        compose.onNodeWithTag("page-panel-collapse").performClick()
        compose.onNodeWithTag("page-card").assertIsDisplayed()
    }

    @Test
    fun questionOpensThePanelAndEndedRunReturnsToTheBar() {
        start()
        compose.runOnIdle { chat.show("conv-1", card(TaskState.Running(1, "")), thread) }
        compose.onNodeWithTag("page-card").assertIsDisplayed()
        compose.runOnIdle { chat.show("conv-1", card(TaskState.WaitingInput("Which color?", listOf("Midnight black", "Cloud white"))), thread) }
        compose.onNodeWithTag("page-panel").assertIsDisplayed()
        compose.onNodeWithText("Midnight black").assertIsDisplayed()
        compose.runOnIdle {
            chat.show("conv-1", card(TaskState.Succeeded("Added")), thread)
            chat.open = false
        }
        compose.onNodeWithTag("page-ask-bar").assertIsDisplayed()
    }

    
    @Test
    fun drawerRowShowsTheWebTagAndSite() {
        compose.setContent {
            EzerTheme {
                Column {
                    ConversationRowContent(DrawerConversation("a", "Pick noise cancelling headphones", "", false, false, true, site = "shop.example.com"))
                    ConversationRowContent(DrawerConversation("b", "Tomorrow morning alarm", "", false, false, true))
                }
            }
        }
        compose.onNodeWithTag("conversation-web").assertIsDisplayed()
        compose.onNodeWithText(PageAskCopy.WEB).assertIsDisplayed()
        compose.onNodeWithText("shop.example.com").assertIsDisplayed()
        compose.onNodeWithText("Tomorrow morning alarm").assertIsDisplayed()
        compose.onAllNodesWithTag("conversation-web").assertCountEquals(1)
    }
}
