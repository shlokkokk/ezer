package com.shlok.ezer.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.RecommendedTaskStore
import com.shlok.ezer.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import com.shlok.ezer.chat.ui.ChatScreen
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.chat.ui.TaskActions
import com.shlok.ezer.chat.ui.draft
import com.shlok.ezer.settings.ui.models.use
import com.shlok.ezer.chat.ui.AttachCopy
import com.shlok.ezer.task.ui.RecommendedTasksScreen

@RunWith(AndroidJUnit4::class)
class SavedTasksDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, "saved-tasks-test-${UUID.randomUUID()}").apply { mkdirs() }
    private val taskFile = File(directory, "tasks.json")
    private val tasks = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
    private val conversations = ConversationStore(File(directory, "chats"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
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

    @After fun cleanUp() { scope.cancel(); directory.deleteRecursively() }

    
    private var page by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var hosted = false

    private fun host(content: @Composable () -> Unit) {
        compose.runOnUiThread { page = content }
        if (!hosted) {
            hosted = true
            compose.setContent { page?.invoke() }
        }
        compose.waitForIdle()
    }

    
    private fun pickInChat(title: String) {
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        compose.onNodeWithTag("plus-reuse").performScrollTo().performClick()
        compose.onNodeWithText(title).performScrollTo().performClick()
    }

    private fun show(): ChatViewModel {
        val vm = ChatViewModel(scope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None),
            actions, conversations, sandboxReady = MutableStateFlow(true),
            io = Dispatchers.Main.immediate)
        compose.runOnUiThread { vm.openConversation("history") }
        host {
            ChatScreen(vm, Prerequisites.Check(emptyList()), MutableStateFlow<Bitmap?>(null), MutableStateFlow(false),
                reduceMotion = true, onOpenDrawer = {}, openSettings = {}, recommendations = tasks)
        }
        return vm
    }

    
    private val used = mutableListOf<String>()
    private fun showSavedTasks() = host { RecommendedTasksScreen(tasks, onBack = {}, onUse = { used += it }) }

    @Test fun saveHistoryEditAndReuseWithoutSendingOrLosingDraft() {
        val prompt = "Open the browser, search for Japanese kana study material, and list three practice methods for beginners."
        val original = Turn("> [Quoting your earlier reply]\n> Learn kana first, then practice words.\n\n$prompt", "Study material is ready.", "succeeded")
        conversations.append("history", original)
        val historyBefore = conversations.turns("history")
        show()
        compose.onNodeWithText("Study material is ready.").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-save-task").assertDoesNotExist()
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("message-menu").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText(prompt).performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-save-task").performClick()
        compose.onNodeWithTag("saved-task-prompt").assert(hasText(prompt))
        compose.onNodeWithTag("saved-task-title").performTextReplacement("Japanese starter material")
        snapshot("save")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        assertEquals(historyBefore, conversations.turns("history"))

        showSavedTasks()
        snapshot("list")
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithText("Japanese starter material").performClick()
        val edited = "$prompt\nInclude source links."
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement(edited)
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.single().prompt == edited }
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
        assertEquals(tasks.tasks.value, reopened.tasks.value)
        assertTrue(started.isEmpty())
    }

    
    @Test fun tappingTaskHandsPromptToNewChat() {
        tasks.add("Organize downloads", "Look at the Download folder and list files by type.")
        tasks.add("Compare prices", "Compare the price of {{product}} on Amazon and eBay", fillIn = true)
        showSavedTasks()
        compose.onNodeWithText("Organize downloads").performClick()
        assertEquals(listOf("Look at the Download folder and list files by type."), used)
        compose.onNodeWithText("Compare prices").performClick()
        compose.onNodeWithTag("task-fill-0").performTextReplacement("headphones")
        compose.onNodeWithTag("task-fill-apply").performClick()
        assertEquals("Compare the price of headphones on Amazon and eBay", used.last())
        assertTrue(started.isEmpty())
    }

    
    @Test fun settingsListDeletesOnlyInEditMode() {
        tasks.add("Organize downloads", "Look at the Download folder and list files by type.")
        host { RecommendedTasksScreen(tasks, onBack = {}) }
        compose.onNodeWithText("Organize downloads").assertExists()
        compose.onNodeWithTag("recommendations-minus").assertDoesNotExist()
        compose.onNodeWithContentDescription("Delete").assertDoesNotExist()
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithTag("recommendations-minus").performClick()
        compose.onNodeWithTag("recommendations-delete").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.isEmpty() }
        compose.onNodeWithTag("recommendations-edit-mode").assertDoesNotExist()
        assertTrue(started.isEmpty())
    }

    @Test fun manuallyCreateValidateCancelAndDelete() {
        showSavedTasks()
        compose.onNodeWithText("Add task").performClick()
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Enter a title").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Enter a title").assertExists()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("Organize downloads")
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement("Look at the Download folder and list files by type.")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithText("Organize downloads").performClick()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("Cancelled edit")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Organize downloads").assertExists()
        compose.onNodeWithTag("recommendations-minus").performClick()
        compose.onNodeWithTag("recommendations-delete").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.isEmpty() }
        compose.onNodeWithText("No saved tasks").assertExists()
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { listOf("Do not restore" to "Default content") } }
        assertTrue(reopened.tasks.value.isEmpty())
        assertTrue(started.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun insertFieldsAndReuseForPurchasingLearningAndRepairs() {
        showSavedTasks()
        compose.onNodeWithText("Add task").performClick()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("Summarize requests")
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement("Check test contact")
        compose.onNodeWithTag("saved-task-prompt").performTextInputSelection(androidx.compose.ui.text.TextRange(2, 7))
        for ((name, suffix) in listOf("contact" to " over ", "time range" to " and summarize ", "focus" to ".")) {
            compose.onNodeWithTag("task-field-add").performScrollTo().performClick()
            compose.onNodeWithTag("task-field-insert").assertIsNotEnabled()
            compose.onNodeWithTag("task-field-name").performTextReplacement(name)
            compose.onNodeWithTag("task-field-insert").performClick()
            compose.onNodeWithTag("saved-task-prompt").performTextInput(suffix)
        }
        val template = "Check messages from {{contact}} over {{time range}} and summarize {{focus}}."
        compose.onNodeWithTag("saved-task-prompt").assert(hasText("Check messages from contact over time range and summarize focus."))
        snapshot("template-editor")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        assertTrue(tasks.tasks.value.single().fillIn)
        show()
        pickInChat("Summarize requests")
        compose.onNodeWithTag("task-fill-apply").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("")

        var previous = ""
        val scenarios = listOf(
            listOf("Test purchasing", "last three days", "size, quantity and delivery date"),
            listOf("Japanese study group", "Today", "kana memory tricks"),
            listOf("Repair technician", "This week", "symptoms, address and visit time"),
        )
        for ((index, values) in scenarios.withIndex()) {
            pickInChat("Summarize requests")
            compose.onNodeWithTag("task-fill-0").assert(hasText(""))
            compose.onNodeWithTag("task-fill-apply").assertIsNotEnabled()
            values.forEachIndexed { i, value -> compose.onNodeWithTag("task-fill-$i").performTextReplacement(value) }
            if (index == 0) snapshot("template-form")
            compose.onNodeWithTag("task-fill-apply").performClick()
            if (previous.isNotEmpty()) {
                compose.onNodeWithTag("composer-field").assertTextEquals(previous)
                compose.onNodeWithTag("confirm-replace-draft").performClick()
            }
            previous = "Check messages from ${values[0]} over ${values[1]} and summarize ${values[2]}."
            compose.onNodeWithTag("composer-field").assertTextEquals(previous)
            if (index == 0) snapshot("template-filled")
        }
        assertEquals(template, tasks.tasks.value.single().prompt)
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
        assertEquals(tasks.tasks.value, reopened.tasks.value)
        assertFalse(taskFile.readText().contains("Test purchasing"))
        assertTrue(started.isEmpty())
    }

    @Test fun homeTemplatesProtectDraftAndLegacyBracesStayLiteral() {
        tasks.add("Plain text", "Keep {{content}} as is")
        tasks.add("Study methods", "Search {{topic}} and list practice methods for {{topic}}.", fillIn = true)
        show()
        pickInChat("Plain text")
        compose.onNodeWithTag("composer-field").assertTextEquals("Keep {{content}} as is")
        compose.onNodeWithTag("task-fill-apply").assertDoesNotExist()
        pickInChat("Study methods")
        compose.onNodeWithTag("task-fill-1").assertDoesNotExist()
        compose.onNodeWithTag("task-fill-0").performTextReplacement("Japanese kana")
        compose.onNodeWithTag("task-fill-apply").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("Keep {{content}} as is")
        pickInChat("Study methods")
        compose.onNodeWithTag("task-fill-0").performTextReplacement("Japanese kana")
        compose.onNodeWithTag("task-fill-apply").performClick()
        compose.onNodeWithTag("confirm-replace-draft").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("Search Japanese kana and list practice methods for Japanese kana.")
        assertTrue(started.isEmpty())
    }

    private fun snapshot(name: String) {
        compose.waitForIdle()
        // Window-manager dialog animations are outside Compose idling. Capture the settled window.
        android.os.SystemClock.sleep(800)
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), "saved-task-$name-${bitmap.width}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
