package com.shlok.ezer.task

import android.app.Notification
import android.app.NotificationManager
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.DeviceTaskState
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.pollUntil
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.TaskState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class TaskLiveUpdateDeviceTest {
    @get:Rule val foreground = ActivityScenarioRule(ComponentActivity::class.java)

    @Test fun sameNotificationFollowsTheTaskAndDisappearsWhenItEnds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val nm = context.getSystemService(NotificationManager::class.java)
        val thread = UUID.randomUUID().toString()
        val goal = "First check train seats on Amtrak, then look at hotels on Booking.com, then find guides on Reddit. Ask me which day I leave first."
        val model = ScriptedModel().apply { intent = "ACT" }
        val target = TaskService.openApp(context, thread)
        // Optional time for an observer to inspect the OEM status bar outside Ezer.
        val observeMs = InstrumentationRegistry.getArguments().getString("observeChipMs")?.toLongOrNull()?.coerceIn(0, 30_000) ?: 0
        fun progress() = nm.activeNotifications.firstOrNull {
            it.notification.channelId == TaskService.CHANNEL_PROGRESS && it.notification.contentIntent == target
        }
        fun awaitLabel(text: String) = requireNotNull(pollUntil(15_000) {
            progress()?.takeIf { it.notification.shortCriticalText == text }
        }) { "Missing task notification with label " + text }.also {
            assertTrue(it.notification.hasPromotableCharacteristics())
            assertTrue(it.notification.extras.getBoolean("android.requestPromotedOngoing"))
            Log.i("EzerLiveUpdateTest", "label=${it.notification.shortCriticalText} eligible=${it.notification.hasPromotableCharacteristics()} allowed=${nm.canPostPromotedNotifications()} promoted=${it.notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0}")
            if (observeMs > 0) SystemClock.sleep(observeMs)
        }
        val env = testTasks
        val primary = env.modelFactory
        val light = env.lightModelFactory
        val vision = env.visionModelFactory
        check(!DeviceTaskState.busy.value)
        try {
            env.modelFactory = { _, _ -> model }
            env.lightModelFactory = { _, _ -> null }
            env.visionModelFactory = { _, _ -> null }
            TaskService.start(context, goal, thread)
            model.awaitCall()
            val running = awaitLabel("1/3 Check tickets")
            // wait is local and side-effect-free; the progress block is the same one used by a real task.
            model.feed("wait", """{"seconds":0.3}""", """<task_progress>{"metric":{"name":"private items","done":2,"total":5}}</task_progress>""")
            model.awaitCall()
            assertEquals(running.key, awaitLabel("1/3 Check tickets").key)
            model.feed("ask_user", """{"prompt":"Which day do you want to leave?"}""")
            assertEquals(running.key, awaitLabel(S.taskEngine.chatWaitAnswer).key)
            val id = DeviceTaskState.runs.value.single { it.conversationId == thread }.key
            TaskService.answer(context, "Friday", id)
            model.awaitCall()
            // After ask_user the agent can request one follow-up before accepting the final answer.
            repeat(2) { model.answer("Friday.") }
            val cleared = pollUntil(15_000) { true.takeIf { !DeviceTaskState.busy.value && progress() == null } }
            assertNotNull("state=${DeviceTaskState.state.value.javaClass.simpleName}, busy=${DeviceTaskState.busy.value}, remaining=${progress()?.id}", cleared)
            assertEquals("Friday.", (DeviceTaskState.state.value as TaskState.Succeeded).answer)
        } finally {
            DeviceTaskState.run(thread)?.let {
                TaskService.cancel(context, it.key)
                pollUntil(10_000) { true.takeIf { !DeviceTaskState.busy.value } }
            }
            env.modelFactory = primary
            env.lightModelFactory = light
            env.visionModelFactory = vision
            ConversationStore.shared(context).delete(thread)
            nm.activeNotifications.filter { it.notification.contentIntent == target }.forEach { nm.cancel(it.tag, it.id) }
        }
    }
}
