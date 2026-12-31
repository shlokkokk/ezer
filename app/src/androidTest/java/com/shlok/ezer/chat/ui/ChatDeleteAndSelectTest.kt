package com.shlok.ezer.chat.ui

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.DeleteImpact
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.RecommendedTaskStore
import com.shlok.ezer.takeover.Takeover
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatDeleteAndSelectTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = ConversationStore(File(context.cacheDir, "chat-delete-test-" + UUID.randomUUID()))
    private val recommendations = RecommendedTaskStore(File(context.cacheDir, "recommendations-" + UUID.randomUUID())).also {
        it.ensureLoaded { emptyList() }
    }
    private val removed = mutableListOf<String>()
    private val started = mutableListOf<String>()

    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { started += goal }
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private fun vm(impact: DeleteImpact = DeleteImpact(runningTask = false, schedules = 0), attachments: Boolean = false) = ChatViewModel(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
        deletionImpact = { impact },
        removeConversation = { removed += it; store.delete(it) },
        branchTitle = { it + " · branch" },
        sandboxReady = MutableStateFlow(attachments),
        io = Dispatchers.Main.immediate,
    )

    private fun show(vm: ChatViewModel, drawerOpen: Boolean) {
        compose.setContent {
            ChatWithDrawer(
                vm, Prerequisites.Check(emptyList()), reduceMotion = true,
                conversations = { store.list() }, conversationChanges = store.changes, conversationTitle = store::title,
                onSettings = {}, reopen = drawerOpen,
            ) { open ->
                ChatScreen(vm, Prerequisites.Check(emptyList()), MutableStateFlow(null), MutableStateFlow(false), reduceMotion = true,
                    onOpenDrawer = open, openSettings = {}, recommendations = recommendations)
            }
        }
        compose.waitForIdle()
    }

    @Test fun typingNewDraftKeepsFocusAndBothDraftsCanBeReopenedFromTheDrawer() {
        val vm = vm()
        show(vm, drawerOpen = false)
        compose.onNodeWithTag("composer-field").performClick().performTextInput("First draft")
        compose.onNodeWithTag("composer-field").assertIsFocused()
        compose.onNode(hasContentDescription("New chat") and hasAnyAncestor(hasTestTag("drawer")).not()).performClick()
        compose.onNodeWithTag("composer-field").assert(hasText(""))
        compose.onNodeWithTag("composer-field").performTextReplacement("Second draft")
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasTestTag("conversation-row") and hasText("First draft")).performClick()
        compose.onNodeWithTag("composer-field").assertTextContains("First draft")
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasTestTag("conversation-row") and hasText("Second draft")).performClick()
        compose.onNodeWithTag("composer-field").assertTextContains("Second draft")
        assertTrue(started.isEmpty())
    }

    @Test fun conversationSwitchRestoresTextAttachmentAndQuoteTogether() {
        store.append("a", Turn("Weather", "sunny", "succeeded"))
        store.append("b", Turn("Book tickets", "Done", "succeeded"))
        val vm = vm(attachments = true)
        compose.runOnUiThread { vm.openConversation("a") }
        show(vm, drawerOpen = false)
        compose.onNodeWithTag("composer-field").performTextReplacement("Next week plans")
        compose.runOnUiThread {
            vm.quote(QuoteMessage.From.Ezer, "sunny")
            vm.attach(listOf("content://test/plan.pdf"))
        }
        compose.waitForIdle()
        compose.onNodeWithText("plan.pdf").assertExists()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("drawer"))).performScrollToNode(hasText("Book tickets"))
        compose.onNode(hasTestTag("conversation-row") and hasText("Book tickets")).performClick()
        compose.onNodeWithTag("composer-field").assert(hasText(""))
        compose.onNodeWithText("plan.pdf").assertDoesNotExist()
        compose.onNodeWithTag("composer-field").performTextReplacement("Weekend train tickets")
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasTestTag("conversation-row") and hasText("Weather")).performClick()
        compose.onNodeWithTag("composer-field").assertTextContains("Next week plans")
        compose.onNodeWithText("plan.pdf").assertExists()
        compose.onNodeWithContentDescription("Remove quote").assertExists()
        compose.onNodeWithContentDescription(AttachCopy.ADD).assertExists()
        assertTrue(started.isEmpty())
    }

    @Test fun savedStateRestoresConversationTextsIntoARecreatedModel() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        var current: ChatViewModel? = null
        restoration.setContent {
            val model = androidx.compose.runtime.remember { vm() }
            current = model
            ChatScreen(model, Prerequisites.Check(emptyList()), MutableStateFlow(null), MutableStateFlow(false),
                reduceMotion = true, onOpenDrawer = {}, openSettings = {}, recommendations = recommendations)
        }
        compose.runOnIdle { current!!.openConversation("a") }
        compose.onNodeWithTag("composer-field").performTextReplacement("A preserved")
        compose.runOnIdle { current!!.openConversation("b") }
        compose.onNodeWithTag("composer-field").performTextReplacement("B preserved")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("composer-field").assertTextContains("B preserved")
        compose.runOnIdle { current!!.openConversation("a") }
        compose.onNodeWithTag("composer-field").assertTextContains("A preserved")
    }

    @Test fun longPressARowAsksThenDeletes() {
        store.append("a", Turn("Check weather", "sunny", "succeeded"))
        store.setTitle("a", "Weather")
        store.append("b", Turn("Book tickets", "Done", "succeeded"))
        val vm = vm(DeleteImpact(runningTask = true, schedules = 2))
        show(vm, drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-delete").performClick()
        compose.onNodeWithText("Delete this chat?").assertExists()
        val body = compose.onNodeWithTag("delete-conversation-body").fetchSemanticsNode().config
            .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        assertTrue(body, "Weather" in body && "Stop" in body && "2" in body && "Keep" in body)

        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertTrue(removed.isEmpty())

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-delete").performClick()
        compose.onNodeWithTag("confirm-delete-conversation").performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { removed.isNotEmpty() }
        assertEquals(listOf("a"), removed)
        assertEquals(0, compose.onAllNodesWithText("Weather").fetchSemanticsNodes().size)
        compose.onNodeWithText("Book tickets").assertExists()
    }

    
    @Test fun selectModeDeletesSeveralChatsAtOnce() {
        listOf("a" to "Weather", "b" to "Book tickets", "c" to "Weekly report").forEach { (id, title) ->
            store.append(id, Turn("Tell me about $title", "OK", "succeeded"))
            store.setTitle(id, title)
        }
        val vm = vm(DeleteImpact(runningTask = true, schedules = 2))
        show(vm, drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-select").performClick()
        compose.onNodeWithText("1 selected").assertExists()
        compose.onNode(hasTestTag("conversation-row") and hasText("Weather")).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("conversation-check", useUnmergedTree = true).assertCountEquals(3)
        compose.onNodeWithText("0 selected").assertExists()
        compose.onNodeWithTag("drawer-delete-selected").assertIsNotEnabled()

        compose.onNodeWithTag("drawer-select-all").performClick()
        compose.onNodeWithText("3 selected").assertExists()
        compose.onNodeWithTag("drawer-select-all").performClick()
        compose.onNodeWithText("0 selected").assertExists()

        compose.onNode(hasTestTag("conversation-row") and hasText("Weather")).performClick()
        compose.onNode(hasTestTag("conversation-row") and hasText("Weekly report")).performClick()
        compose.onNodeWithText("2 selected").assertExists()

        compose.onNodeWithTag("drawer-delete-selected").performClick()
        compose.onNodeWithText("Delete selected chats?").assertExists()
        val body = compose.onNodeWithTag("delete-many-conversation-body").fetchSemanticsNode().config
            .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        assertTrue(body, "2" in body && "Stop" in body && "4" in body && "Keep" in body)

        compose.onNodeWithTag("dismiss-delete-many-conversation").performClick()
        compose.waitForIdle()
        assertTrue(removed.isEmpty())
        compose.onNodeWithText("2 selected").assertExists()

        compose.onNodeWithTag("drawer-delete-selected").performClick()
        compose.onNodeWithTag("confirm-delete-many-conversation").performClick()
        compose.waitUntil(5_000) { removed.size == 2 }
        assertEquals(setOf("a", "c"), removed.toSet())
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Weather").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Weekly report").fetchSemanticsNodes().size)
        compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("drawer"))).performScrollToNode(hasText("Book tickets"))
        compose.onNodeWithText("Book tickets").assertExists()
        compose.onNodeWithTag("drawer-select-bar").assertDoesNotExist()
        compose.onNodeWithTag("drawer-select-cancel").assertDoesNotExist()
        compose.onNode(hasTestTag("conversation-row") and hasText("Book tickets")).performClick()
        compose.waitUntil(5_000) { vm.ui.value.conversationId == "b" }
    }

    
    @Test fun longPressShowsTheThreeActions() {
        store.append("a", Turn("Check weather", "sunny", "succeeded"))
        store.setTitle("a", "Weather")
        show(vm(), drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu").assertExists()
        compose.onNodeWithTag("drawer-menu-pin").assert(hasText("Pin"))
        compose.onNodeWithTag("drawer-menu-rename").assert(hasText("Rename"))
        compose.onNodeWithTag("drawer-menu-delete").assert(hasText("Delete"))
        compose.onNodeWithText("Unpin").assertDoesNotExist()
        assertEquals(1, compose.onAllNodesWithText("Weather").fetchSemanticsNodes().size)
        assertEquals("Weather", store.title("a"))
        assertEquals(null, store.pinnedAt("a"))
    }

    
    @Test fun tappingOutsideClosesTheMenu() {
        store.append("a", Turn("Check weather", "sunny", "succeeded"))
        store.setTitle("a", "Weather")
        show(vm(), drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-pin").assertExists()
        compose.onNodeWithTag("drawer-menu").performTouchInput { click(percentOffset(0.95f, 0.95f)) }
        compose.waitForIdle()
        compose.onNodeWithTag("drawer-menu").assertDoesNotExist()
        compose.onNodeWithTag("drawer-menu-pin").assertDoesNotExist()
        compose.onNodeWithText("Weather").assertExists()
        assertTrue(removed.isEmpty())
        assertEquals("Weather", store.title("a"))
        assertEquals(null, store.pinnedAt("a"))
    }

    
    @Test fun renameUpdatesTheRow() {
        store.append("a", Turn("Check weather", "sunny", "succeeded"))
        store.setTitle("a", "Weather")
        show(vm(), drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-rename").performClick()
        compose.onNodeWithTag("rename-conversation-field").assert(hasText("Weather"))
        compose.onNodeWithTag("rename-conversation-field").performTextReplacement("   ")
        compose.onNodeWithTag("confirm-rename-conversation").assertIsNotEnabled()
        compose.onNodeWithTag("rename-conversation-field").performTextReplacement("Boston trip")
        compose.onNodeWithTag("confirm-rename-conversation").performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Boston trip").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, compose.onAllNodesWithText("Weather").fetchSemanticsNodes().size)
        assertEquals("Boston trip", store.title("a"))
        assertTrue(!store.setTitle("a", "Weather"))
    }

    
    @Test fun pinMovesTheRowToTheTop() {
        store.append("a", Turn("Check weather", "sunny", "succeeded"))
        store.setTitle("a", "Weather")
        store.append("b", Turn("Book tickets", "Done", "succeeded"))
        show(vm(), drawerOpen = true)
        compose.onAllNodesWithTag("conversation-pin", useUnmergedTree = true).assertCountEquals(0)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-pin").assert(hasText("Pin")).performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("conversation-pin", useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Pin").assertExists()
        compose.onAllNodesWithTag("conversation-row")[0].assert(hasText("Weather"))
        assertTrue(store.pinnedAt("a") != null)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-pin").assert(hasText("Unpin")).performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("conversation-pin", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Pin").assertDoesNotExist()
        assertEquals(null, store.pinnedAt("a"))
    }

    @Test fun answerAndUserTextAreSelectableFromTheMenu() {
        store.append("s", Turn("What is the weather today", "Boston is **sunny** today, see [weather](https://example.com)", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("s") }
        show(vm, drawerOpen = false)

        compose.onNode(hasText("Boston is ", substring = true) and hasAnyAncestor(hasTestTag("selectable-answer"))).assertDoesNotExist()
        compose.onNodeWithText("Boston is ", substring = true).performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-select").assert(hasText("Select text")).performClick()
        compose.waitForIdle()
        val answer = compose.onNode(hasText("Boston is ", substring = true) and hasAnyAncestor(hasTestTag("selectable-answer")))
        answer.assertExists()
        answer.performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("message-menu").assertDoesNotExist()
        compose.onNodeWithTag("drawer").assertIsNotDisplayed()

        compose.onNodeWithText("What is the weather today").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-select").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("What is the weather today") and hasAnyAncestor(hasTestTag("selectable-user"))).assertExists()
    }

    @Test fun longPressQuoteThenSend() {
        store.append("q", Turn("What is the weather today", "Boston is **sunny**", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("q") }
        show(vm, drawerOpen = false)

        compose.onNodeWithText("Boston is sunny").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-copy").assert(hasText("Copy"))
        compose.onNodeWithTag("message-menu-quote").assert(hasText("Quote")).performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("message-menu").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("quote-chip").assertExists()

        compose.onNodeWithTag("composer-field").performTextReplacement("And tomorrow?")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        assertEquals(listOf("> [Quoting your earlier reply]\n> Boston is sunny\n\nAnd tomorrow?"), started)
        compose.onNodeWithTag("quote-chip").assertDoesNotExist()
        compose.onNodeWithTag("sent-quote").assertExists()

        compose.runOnUiThread { vm.quote(QuoteMessage.From.You, "What is the weather today") }
        compose.onNodeWithContentDescription("Remove quote").performClick()
        compose.onNodeWithTag("quote-chip").assertDoesNotExist()
    }

    @Test fun branchFromAnAnswerOpensTheCopiedChat() {
        store.append("s", Turn("What is the weather today", "Boston is sunny", "succeeded"))
        store.append("s", Turn("And tomorrow?", "Cloudy tomorrow", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("s") }
        show(vm, drawerOpen = false)

        compose.onNodeWithText("Cloudy tomorrow").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-branch").assert(hasText("Branch from here")).performClick()
        compose.waitUntil(10_000) { vm.ui.value.conversationId != "s" }
        val branch = vm.ui.value.conversationId
        assertNotNull(branch)
        assertEquals(listOf("What is the weather today", "And tomorrow?"), store.turns(branch!!).map { it.userText })
        assertEquals("What is the weather today · Branch", store.title(branch))
        assertEquals(store.branchOrigin(branch)?.parentId, "s")
        assertEquals(listOf("What is the weather today", "And tomorrow?"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(2, store.turns("s").size)
    }

    @Test fun retryFromAUserMessagePrefillsTheNewChat() {
        store.append("s", Turn("What is the weather today", "Boston is sunny", "succeeded"))
        store.append("s", Turn("And tomorrow?", "Cloudy tomorrow", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("s") }
        show(vm, drawerOpen = false)

        compose.onNodeWithText("And tomorrow?").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-branch-retry").assert(hasText("Ask again from here")).performClick()
        compose.waitUntil(10_000) { vm.ui.value.conversationId != "s" }
        val branch = vm.ui.value.conversationId
        assertNotNull(branch)
        assertEquals(listOf("What is the weather today"), store.turns(branch!!).map { it.userText })
        assertEquals(false, store.branchOrigin(branch)?.afterTurn)
        compose.onNodeWithTag("composer-field").assertTextContains("And tomorrow?")
    }
}
