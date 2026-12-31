package com.shlok.ezer.task

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.shlok.ezer.core.agent.ProgressCount
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.agent.count
import com.shlok.ezer.core.engine.agent.progress.TaskStage
import com.shlok.ezer.core.run.Delivery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationLookTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private fun builder() = Notification.Builder(context, "c").setContentTitle("Buy a ring for Anna").setContentText("Paying 900")
    private fun Notification.text() = extras.keySet().mapNotNull { extras.get(it)?.toString() }.joinToString()

    @Test
    fun aBarNeedsARealCount() {
        val shown = builder().showCount(ProgressCount(3, 7), longText = false).build()
        assertEquals(3 to 7, shown.extras.getInt(Notification.EXTRA_PROGRESS) to shown.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertEquals(0, builder().showCount(null, longText = false).build().extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        // A task of one piece has nothing to count: the line would only be empty.
        assertEquals(0, builder().showCount(ProgressCount(0, 1), longText = false).build().extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertNull(RunProgress.Batch(4).count)
        assertNull(RunProgress.Replay(1, 0).count)
        assertEquals(ProgressCount(5, 5), RunProgress.Replay(9, 5).count)
        // The second of three stages is still being worked on.
        assertEquals(ProgressCount(1, 3), TaskStage(2, 3, "buy", "buy").count)
    }

    @Test
    fun theLockScreenTellsNothingOfTheTask() {
        val stop = Notification.Action.Builder(null, "Stop", PendingIntent.getActivity(context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)).build()
        val n = builder().addAction(stop).privateWhenLocked(context, "c", "Ezer is working", ProgressCount(1, 2), listOf(stop)).build()
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        val locked = n.publicVersion
        assertEquals("Ezer is working", locked.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(listOf("Stop"), locked.actions.map { it.title })
        for (secret in listOf("Anna", "900")) assertFalse(secret, secret in locked.text())
    }

    @Test
    fun aResultIsHiddenToo() {
        TaskService.notifyDelivery(context, Delivery.Notice("n", "chat", "Your code is 4711"), resultId = 1)
        val sent = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertEquals("Your code is 4711", sent.extras.getString(Notification.EXTRA_TEXT))
        assertFalse("4711" in sent.publicVersion.text())
    }

    /** Android 14 refuses an open intent that anybody could fill in, and a locked phone must not start tasks. */
    @Test
    fun aResultCanBeAnswered() {
        TaskService.notifyDelivery(context, Delivery.Result("r", "chat", "Done"), resultId = 7)
        val reply = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single().actions.single()
        assertEquals(1, reply.remoteInputs.size)
        assertEquals(true, reply.isAuthenticationRequired)
        val intent = shadowOf(reply.actionIntent).savedIntent
        assertEquals(TaskService::class.java.name, intent.component?.className)
        assertEquals("chat", intent.getStringExtra(TaskService.EXTRA_CONVERSATION))
    }
}
