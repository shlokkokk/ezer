package com.shlok.ezer.chat.ui

import com.shlok.ezer.EnglishUi
import com.shlok.ezer.DeviceTaskState
import android.app.UiAutomation
import kotlinx.coroutines.runBlocking
import com.shlok.ezer.cap.sandbox.ShareExporter
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSource
import com.shlok.ezer.core.engine.model.metered
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.chat.ConversationStore
import androidx.compose.ui.test.onAllNodesWithContentDescription
import android.net.Uri
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import com.shlok.ezer.ui.viewer.FileViewerActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EzerApp
import com.shlok.ezer.cap.phone.a11y.DeviceSupport
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.SETTINGS
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.pollUntil
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.sh
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.task.ScriptedModel
import com.shlok.ezer.task.TaskService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import com.shlok.ezer.task.testTasks
import com.shlok.ezer.task.TaskEnvironment
import com.shlok.ezer.settings.ui.models.use
import com.shlok.ezer.ui.MainActivity
import com.shlok.ezer.ui.typeAndSend

@RunWith(AndroidJUnit4::class)
class ChatScreenDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val model = ScriptedModel().apply { intent = "ACT" }
    private val vm get() = (context.applicationContext as EzerApp).chat
    private val anyway = Prerequisites.Check(emptyList())

    @Before
    fun setUp() {
        DeviceSupport.shell()
        DeviceSupport.service()
        sh("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        testTasks.modelFactory = { _, _ -> model }
        testTasks.lightModelFactory = { _, _ -> null }
        testTasks.visionModelFactory = { _, _ -> null }
        File(context.getExternalFilesDir(null), "shots").mkdirs()
        DeviceTaskState.runs.value.forEach { it.cancel() }
        pollUntil(20_000) { DeviceTaskState.busy.value.takeIf { !it } }
        assertNotNull("composer never went idle", pollUntil(20_000) { true.takeIf { !vm.busy() } })
        compose.runOnUiThread { vm.newConversation() }
        compose.waitForIdle()
        assertTrue("not a fresh conversation: ${vm.ui.value.exchanges}", vm.ui.value.exchanges.isEmpty())
    }

    @After
    fun tearDown() {
        DeviceTaskState.runs.value.forEach { it.cancel() }
        TaskService.cancel(context)
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf { !it.active() } }
        pollUntil(20_000) { DeviceTaskState.busy.value.takeIf { !it } }
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
        testTasks.visionModelFactory = TaskEnvironment.defaultVisionModelFactory
    }

    private fun TaskState.active() = this !is TaskState.Succeeded && this !is TaskState.Failed && this !is TaskState.Cancelled && this != TaskState.Idle

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(400)
        compose.waitForIdle()
        val bmp = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot()
        File(context.getExternalFilesDir(null), "shots/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    
    private fun topResumed(dump: String): String? =
        dump.lineSequence().firstOrNull { it.contains("topResumedActivity") || it.contains("mResumedActivity") }

    
    private fun onTop(cls: Class<*>): Boolean {
        val line = topResumed(sh("dumpsys activity activities")) ?: return false
        val short = "${context.packageName}/" + cls.name.removePrefix(context.packageName)
        return line.contains("$short ") || line.contains("${context.packageName}/${cls.name} ")
    }

    
    private fun openTaskConversation(): String {
        val id = ConversationStore.shared(context).newConversation()
        ConversationStore(context).setDeskParent(id, "desk-test-parent-$id")
        compose.runOnUiThread { vm.openConversation(id) }
        compose.waitUntil(5_000) { vm.ui.value.conversationId == id }
        compose.waitForIdle()
        return id
    }

    private fun awaitState(predicate: (TaskState) -> Boolean): TaskState =
        pollUntil(15_000) { DeviceTaskState.state.value.takeIf(predicate) } ?: error("state never matched: ${DeviceTaskState.state.value}")

    @Test
    fun titleShowsLiveAndCompletedConversationUsage() {
        val counted = object : ChatModel by model {
            override val name = "fixture"
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                if (tools.isEmpty()) return ModelReply(listOf(Part.Text("OK")), StopReason.EndTurn, Usage(0, 0))
                return model.complete(system, messages, tools).copy(usage = Usage(1_000, 120, 800))
            }
        }.metered(UsageSource("fixture", "Fixture", "fixture", UsagePurpose.Main), UsageSink { _, _ -> })
        testTasks.modelFactory = { _, _ -> counted }

        fun open() = compose.onNodeWithTag("chat-usage-title").performClick()
        fun waitFor(text: String) = compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        fun close() = compose.onNodeWithTag("close-conversation-usage").performClick()
        // The user's configured start page can be Personal or onboarding. Open this chat via its normal entry point.
        val id = ConversationStore.shared(context).newConversation()
        ConversationStore(context).setDeskParent(id, "desk-test-parent-$id")
        compose.runOnUiThread {
            // A chat without a message is only there while it is the open one.
            vm.switchTo(id)
            val intent = android.content.Intent(compose.activity.intent).putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, id)
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(compose.activity, intent)
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("chat-usage-title").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { assertTrue(vm.send("Hello", anyway)) }
        model.awaitCall()
        open()
        waitFor("Latest main model request")
        compose.onNodeWithText("System prompt and tool definitions").assertExists()
        model.answer("Hello.")
        waitFor("This chat: 1.1K tokens")
        compose.onNodeWithText("80%").assertExists()
        close()
        compose.waitUntil(15_000) { !vm.busy() }
        compose.onNodeWithText("80%").assertDoesNotExist()
        compose.runOnUiThread { assertTrue(vm.send("ask again", anyway)) }
        model.awaitCall()
        model.answer("OK.")
        compose.waitUntil(15_000) { !vm.busy() }
        open()
        waitFor("This chat: 2.2K tokens")
        compose.onNodeWithText("80%").assertExists()
        close()
        compose.runOnUiThread { vm.newConversation() }
        open()
        waitFor("Nothing used yet. Tokens show up here once Ezer has answered.")
        compose.onNodeWithText("No context breakdown recorded yet.").assertExists()
    }

    @Test
    fun runsTaskWithStepsPipAndResult() {
        shot("01-idle")

        openTaskConversation()
        compose.typeAndSend("Open Settings and check the battery")
        if (vm.ui.value.blocked != null) {
            shot("02-blocked")
            compose.onNode(hasSetTextAction()).performTextClearance()
            compose.runOnUiThread { vm.dismissBlocked(); assertTrue(vm.send("Open Settings and check the battery", anyway)) }
        }

        assertEquals(1, model.awaitCall().number)
        model.feed("phone_launch_app", """{"package":"$SETTINGS","reason":"Open system Settings first"}""")
        assertEquals(2, model.awaitCall().number)
        model.feed("phone_observe", """{"reason":"Look at what is on the Settings home page"}""")
        assertEquals(3, model.awaitCall().number)
        assertNotNull(pollUntil(5_000) { DeviceTaskState.frames.value })
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Viewed Settings").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("s0").assertExists()
        compose.onNode(hasText(ChatCopy.placeholder(ComposerMode.Busy, hasHistory = true)) or
            hasText(ChatCopy.voicePlaceholder(ComposerMode.Busy), substring = true)).assertExists()
        assertTrue(vm.ui.value.pip.visible)
        shot("03-running-collapsed")

        compose.onNodeWithContentDescription("Ezer’s virtual screen").performClick()
        compose.waitForIdle()
        assertTrue(vm.ui.value.pip.expanded)
        shot("04-running-expanded")
        compose.onNodeWithContentDescription("Collapse").performClick()
        compose.waitForIdle()

        val d = context.resources.displayMetrics.density
        val pip = compose.onNodeWithContentDescription("Ezer’s virtual screen").fetchSemanticsNode().boundsInWindow
        val x = pip.center.x
        val y = pip.center.y
        sh("input swipe ${x.toInt()} ${y.toInt()} ${(x - 250 * d).toInt()} ${(y - 300 * d).toInt()} 120")
        compose.waitForIdle()
        val moved = compose.onNodeWithContentDescription("Ezer’s virtual screen").fetchSemanticsNode().boundsInWindow
        assertTrue("pip did not move up-left: $pip -> $moved", moved.center.x < x && moved.center.y < y)
        shot("05-dragged")

        model.feed("hand_to_user", """{"reason":"captcha","message":"Settings showed a verification (scripted demo); you need to handle it."}""")
        awaitState { it is TaskState.WaitingTakeover }
        compose.waitForIdle()
        assertTrue(vm.ui.value.pip.expanded)
        compose.onNodeWithText("Take over", substring = true).assertExists()
        shot("06-takeover")

        compose.onNodeWithContentDescription("Collapse").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cancel task").performClick()
        awaitState { it == TaskState.Cancelled }
        compose.onNodeWithText("Cancelled", substring = true).assertExists()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Stopped. Actions before stop:", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("06b-stopped-summary")

        compose.runOnUiThread { assertTrue(vm.send("What does Settings say about the battery", anyway)) }
        model.awaitCall()
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""", say = "Open Settings")
        model.awaitCall()
        model.answer("Scripted demo: battery info is under \"Settings > Battery\".")
        awaitState { it is TaskState.Succeeded }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithContentDescription("Source", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(2, compose.onAllNodesWithText("See how it went", substring = true).fetchSemanticsNodes().size)
        shot("07-done")

        compose.onNodeWithContentDescription("Menu").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("drawer").assertIsDisplayed()
        compose.onNodeWithTag("drawer-search").assertIsDisplayed()
        compose.onNodeWithText("Project").assertIsDisplayed()
        compose.onNodeWithText("Recent").assertIsDisplayed()
        compose.onNodeWithText("Settings").assertIsDisplayed()
        shot("08-drawer")
    }

    @Test
    fun sentTurnIsVisibleAtTheTailOfALongConversation() {
        val store = ConversationStore(context)
        val id = store.newConversation()
        repeat(30) { i ->
            store.append(id, Turn("Old question $i", "Old answer $i\n" + "This is history content that fills a long chat viewport.\n".repeat(8), "succeeded"), emptyList())
        }
        compose.runOnUiThread { vm.openConversation(id) }
        compose.waitUntil(5_000) { vm.ui.value.conversationId == id && vm.ui.value.exchanges.size == 30 }
        compose.waitForIdle()

        val message = "The newly sent turn must show immediately"
        compose.runOnUiThread { assertTrue(vm.send(message, anyway)) }
        compose.waitUntil(5_000) { vm.ui.value.exchanges.size == 31 }
        compose.onNodeWithText(message).assertIsDisplayed()
    }

    
    @Test
    fun attachButtonHiddenOnlyWhenSandboxUnsupported() {
        val unsupported = SandboxState.get(context).status.value is SandboxStatus.Unsupported
        compose.waitForIdle()
        val nodes = compose.onAllNodesWithContentDescription("Add attachment").fetchSemanticsNodes()
        assertEquals("sandbox unsupported=$unsupported", !unsupported, nodes.isNotEmpty())
    }

    
    @Test
    fun fileCardOpens() {
        val ws = SandboxDirs(context).workspace(WorkspaceKey.Conversation("card-device-test")).apply { mkdirs() }
        val f = File(ws, "card.txt").apply { writeText("hello") }
        val name = "ezer-card-${System.currentTimeMillis()}.txt"
        val card = runBlocking { com.shlok.ezer.cap.sandbox.AndroidFdSys.gate.openRead(ws, f.name).use { ShareExporter(context).export(it, name) } }
        val store = ConversationStore(context)
        val id = store.newConversation()
        store.append(id, Turn("Export", "Done", "succeeded"), listOf(card))
        try {
            compose.runOnUiThread { vm.openConversation(id) }
            compose.onNodeWithText(card.name).assertExists()
            compose.onNodeWithText(card.name).performClick()
            val shown = pollUntil(5_000) { true.takeIf { onTop(FileViewerActivity::class.java) } }
            assertNotNull("file viewer did not open: ${topResumed(sh("dumpsys activity activities"))}", shown)
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("viewer.text").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("hello", substring = true, useUnmergedTree = true).assertIsDisplayed()
            shot("file-viewer")
            sh("input keyevent KEYCODE_BACK")
            val back = pollUntil(5_000) { true.takeIf { onTop(MainActivity::class.java) } }
            assertNotNull("back did not return to the chat page", back)
        } finally {
            context.contentResolver.delete(Uri.parse(card.uri), null, null)
            ws.deleteRecursively()
        }
    }

    
    @Test
    fun otherTaskChipSwitches() {
        val models = listOf(ScriptedModel().apply { intent = "ACT" }, ScriptedModel().apply { intent = "ACT" })
        val firstStarted = AtomicBoolean(false)
        testTasks.modelFactory = { _, _ -> if (firstStarted.get()) models[1] else models[0] }
        try {
            val first = openTaskConversation()
            compose.runOnUiThread { assertTrue(vm.send("First task", anyway)) }
            assertEquals(1, models[0].awaitCall().number)
            firstStarted.set(true)
            val second = openTaskConversation()
            compose.runOnUiThread { assertTrue(vm.send("Second task", anyway)) }
            assertEquals(1, models[1].awaitCall().number)
            assertTrue(first != second)

            compose.onNodeWithContentDescription("Menu").performClick()
            compose.waitForIdle()
            val inDrawer = hasAnyAncestor(hasTestTag("drawer"))
            val other = compose.onNode(hasText("First task") and hasText("Running") and inDrawer)
            other.assertIsDisplayed()
            val header = compose.onNode(hasText("Running") and !hasText("First task") and inDrawer)
            header.assertIsDisplayed()
            val headerTop = header.fetchSemanticsNode().boundsInWindow.top
            val otherTop = other.fetchSemanticsNode().boundsInWindow.top
            assertTrue("running entry not under the In progress header: $headerTop vs $otherTop", otherTop > headerTop)
            other.performClick()
            compose.waitForIdle()
            assertEquals(first, vm.ui.value.conversationId)
            assertEquals("First task", vm.ui.value.exchanges.last().goal)
            shot("parallel-drawer")

            models.forEach { it.answer("done") }
            assertNotNull(pollUntil(20_000) { DeviceTaskState.busy.value.takeIf { !it } })
        } finally {
            DeviceTaskState.runs.value.forEach { it.cancel() }
            pollUntil(15_000) { DeviceTaskState.busy.value.takeIf { !it } }
        }
    }
}
