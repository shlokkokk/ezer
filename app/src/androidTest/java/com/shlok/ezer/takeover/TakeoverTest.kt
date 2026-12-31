package com.shlok.ezer.takeover

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.DeviceTaskState
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.cap.phone.a11y.DeviceSupport
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.SETTINGS
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.pollUntil
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.sh
import com.shlok.ezer.cap.phone.shell.AudioMuteLedger
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.shell.IEzerShell
import com.shlok.ezer.task.ScriptedModel
import com.shlok.ezer.task.TaskEnvironment
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.task.testTasks
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TakeoverTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var shell: IEzerShell
    private val model = ScriptedModel()
    private var settingsTask = -1
    private lateinit var priorAudio: String

    @Before
    fun setUp() {
        shell = DeviceSupport.shell()
        DeviceSupport.service()
        sh("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        DeviceSupport.resetScreens()
        priorAudio = shell.getAudioMode(SETTINGS)!!
        testTasks.modelFactory = { _, _ -> model }
        testTasks.lightModelFactory = { _, _ -> null }
        testTasks.visionModelFactory = { _, _ -> null }
    }

    @After
    fun tearDown() {
        TaskService.cancel(context)
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
        if (settingsTask >= 0 && shell.topTaskId(Display.DEFAULT_DISPLAY) == settingsTask) sh("am force-stop $SETTINGS")
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
        testTasks.visionModelFactory = TaskEnvironment.defaultVisionModelFactory
    }

    private fun TaskState.running() = this !is TaskState.Succeeded && this !is TaskState.Failed && this !is TaskState.Cancelled

    private fun awaitState(predicate: (TaskState) -> Boolean): TaskState =
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf(predicate) } ?: error("state never matched: ${DeviceTaskState.state.value}")

    
    private fun attentionRecord() = context.getSystemService(NotificationManager::class.java).activeNotifications
        .firstOrNull { it.notification.channelId == TaskService.CHANNEL_ATTENTION && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }

    private fun attention(): Notification? = attentionRecord()?.notification

    private fun attentionActions(): List<String>? = attention()?.actions?.map { it.title.toString() }

    
    private fun tapAttentionAction(title: String, action: String) {
        val a = attention()?.actions?.firstOrNull { it.title.toString() == title } ?: error("no action $title: ${attentionActions()}")
        assertTrue(a.actionIntent.isActivity)
        context.startActivity(Intent(context, TakeoverActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun attentionTitle(): String? = attention()?.extras?.getCharSequence("android.title")?.toString()

    @Test
    fun handOverMovesToMainAndBack() {
        TaskService.start(context, "Test takeover")
        model.awaitCall()
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        val launched = model.awaitCall()
        val displayId = testTasks.agentDisplayId.value
        assertTrue("no agent display; launch said: " + launched.messages.lastOrNull { it.role == Role.Tool }?.parts, displayId > 0)
        val appTask = shell.topTaskId(displayId)
        assertTrue(appTask >= 0)
        assertEquals(AudioMuteLedger.MUTED_MODE, pollUntil(5_000) { shell.getAudioMode(SETTINGS)?.takeIf { it == AudioMuteLedger.MUTED_MODE } })
        sh("am start --display $displayId -a android.settings.DISPLAY_SETTINGS")
        settingsTask = pollUntil(3_000) { shell.topTaskId(displayId).takeIf { it != appTask } } ?: appTask
        android.util.Log.i("TakeoverTest", "app task $appTask, sub-page task $settingsTask")

        model.feed("hand_to_user", """{"reason":"captcha","message":"Complete the verification on the page"}""")
        assertEquals(TaskState.WaitingTakeover("captcha", "Complete the verification on the page"), awaitState { it is TaskState.WaitingTakeover })
        assertEquals("Needs you: CAPTCHA", pollUntil(5_000) { attentionTitle() })
        assertEquals(listOf("I’ll handle it", "Skip", "Cancel task"), pollUntil(5_000) { attentionActions() })

        tapAttentionAction("I’ll handle it", TaskService.ACTION_TAKE_OVER)
        assertEquals(settingsTask, pollUntil(5_000) { shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { it == settingsTask } })
        assertEquals(priorAudio, pollUntil(5_000) { shell.getAudioMode(SETTINGS)?.takeIf { it == priorAudio } })
        assertEquals(listOf("Done", "I did it myself", "Cancel task"),
            pollUntil(5_000) { attentionActions()?.takeIf { it.size == 3 } })
        Thread.sleep(1_500)
        assertTrue(DeviceTaskState.state.value.toString(), DeviceTaskState.state.value is TaskState.WaitingTakeover)
        assertEquals(Takeover.Stage.HandedOver, DeviceTaskState.takeoverStage.value)

        TaskService.handBack(context)
        val history = model.awaitCall().messages
        assertEquals(settingsTask, pollUntil(5_000) { shell.topTaskId(displayId).takeIf { it == settingsTask } })
        assertTrue(shell.topTaskId(Display.DEFAULT_DISPLAY) != settingsTask)
        assertEquals(AudioMuteLedger.MUTED_MODE, shell.getAudioMode(SETTINGS))
        val last = history.last()
        assertEquals(Role.Tool, last.role)
        val text = last.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(text, "\"outcome\":\"complete\"" in text && AgentLoop.HANDBACK_NOTE in text)
        assertEquals(true, pollUntil(3_000) { if (attentionActions() == null) true else null })

        model.feed("phone_observe")
        val afterObserve = model.awaitCall().messages
        val result = afterObserve.last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single()
        assertTrue(result.content, "\"currentApp\":\"$SETTINGS\"" in result.content)

        val quote = Regex("\"name\":\"([^\"\\\\]{2,40})\"").findAll(result.content).map { it.groupValues[1].substringBefore(',') }
            .firstOrNull { n -> n.count { it.isLetter() } >= 2 && n.none { it.isDigit() } } ?: error("no element name on screen: ${result.content}")
        val answer = "done, Settings has \"$quote\""
        model.answer(answer)
        val end = pollUntil(15_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
        assertTrue("$end", end is TaskState.Succeeded && end.answer == answer)
        pollUntil(10_000) { DeviceTaskState.busy.value.takeIf { !it } }
        assertEquals(priorAudio, shell.getAudioMode(SETTINGS))
    }

    
    private fun requestTakeover(): Int {
        TaskService.start(context, "Test takeover")
        model.awaitCall()
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        val launched = model.awaitCall()
        val displayId = testTasks.agentDisplayId.value
        assertTrue("no agent display; launch said: " + launched.messages.lastOrNull { it.role == Role.Tool }?.parts, displayId > 0)
        settingsTask = shell.topTaskId(displayId)
        assertTrue(settingsTask >= 0)
        model.feed("hand_to_user", """{"reason":"login","message":"Please check in Settings"}""")
        awaitState { it is TaskState.WaitingTakeover }
        pollUntil(5_000) { attentionActions() } ?: error("no takeover notification")
        return displayId
    }

    private fun lastToolResult(history: List<Message>): String {
        val i = history.indexOfLast { it.role == Role.Tool }
        assertTrue("no tool result: " + history.map { "${it.role}/${it.author}:" + it.parts.joinToString("|") { p -> p.toString().take(120) } }, i >= 0)
        assertTrue(history.drop(i + 1).toString(), history.drop(i + 1).all { it.author == Author.Ezer })
        return history[i].parts.filterIsInstance<Part.ToolResult>().single().content
    }

    private fun mainWindows(): String = DeviceSupport.service().windowsOn(Display.DEFAULT_DISPLAY).joinToString {
        "${it.root?.packageName}@${Rect().also(it::getBoundsInScreen).toShortString()}"
    }

    @Test
    fun skipButtonPresent() {
        requestTakeover()
        assertEquals(listOf("I’ll handle it", "Skip", "Cancel task"), attentionActions())
        tapAttentionAction("Skip", TaskService.ACTION_SKIP)
        val text = lastToolResult(model.awaitCall().messages)
        assertTrue(text, "\"outcome\":\"skipped\"" in text && "\"reason\":\"takeover_skipped\"" in text)
        assertTrue(shell.topTaskId(Display.DEFAULT_DISPLAY) != settingsTask)
    }

    @Test
    fun handBackReportsInputCount() {
        requestTakeover()
        tapAttentionAction("I’ll handle it", TaskService.ACTION_TAKE_OVER)
        assertEquals(settingsTask, pollUntil(5_000) { shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { it == settingsTask } })
        assertEquals(Takeover.Stage.HandedOver, pollUntil(5_000) { DeviceTaskState.takeoverStage.value.takeIf { it == Takeover.Stage.HandedOver } })

        repeat(2) { i ->
            val target = pollUntil(5_000) { DeviceSupport.userTappable(Display.DEFAULT_DISPLAY, SETTINGS) } ?: error("tap $i: nothing clickable in settings on the main screen; windows: " + mainWindows() + "; clickables: " + DeviceSupport.describeClickables(Display.DEFAULT_DISPLAY, SETTINGS))
            assertTrue("tap landed on Ezer's own window", DeviceSupport.tapAsUser(Display.DEFAULT_DISPLAY, target.centerX(), target.centerY()))
            Thread.sleep(1_000)
            if (i == 0) {
                sh("input -d ${Display.DEFAULT_DISPLAY} keyevent KEYCODE_BACK")
                Thread.sleep(1_000)
            }
        }

        TaskService.handBack(context)
        val text = lastToolResult(model.awaitCall().messages)
        assertTrue(text, "\"outcome\":\"complete\"" in text)
        val count = Regex("\"inputCount\":(\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: error("no inputCount: $text")
        assertTrue(text, count >= 2)
        assertTrue(text, "\"stoppedAt\":" in text)
    }
}
