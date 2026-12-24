package com.shlok.ezer.task

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.contracts.TaskNotificationChannels
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

/** The next message of a chat, typed into the notification that says a task is finished. */
internal object ReplyToResult {
    const val ACTION = "com.shlok.ezer.task.REPLY_TO_RESULT"
    private const val EXTRA_NOTIFICATION = "result_notification"
    private const val EXTRA_EPOCH = "conversation_epoch"

    /** It starts a task, so a locked phone has to be unlocked first. The intent can be filled in by the system, so it names its receiver. */
    fun action(context: Context, threadId: String, notificationId: Int): Notification.Action {
        val intent = Intent(context, TaskService::class.java).setAction(ACTION)
            .putExtra(TaskService.EXTRA_CONVERSATION, threadId).putExtra(EXTRA_NOTIFICATION, notificationId)
            .putExtra(EXTRA_EPOCH, runCatching { ConversationOps.of(context).epoch(threadId) }.getOrDefault(0L))
        val send = PendingIntent.getForegroundService(context, notificationId, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(null, S.taskEngine.actionReply, send)
            .addRemoteInput(RemoteInput.Builder(TaskService.KEY_REPLY).setLabel(S.taskEngine.resultReplyHint).build())
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true) }
            .build()
    }

    class Reply(val threadId: String, val text: String)

    /** Null when nothing can be sent. A chat that was deleted in the meantime must not come back with one message in it. */
    fun take(context: Context, intent: Intent): Reply? {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TaskService.KEY_REPLY)?.toString()?.trim().orEmpty()
        val threadId = intent.getStringExtra(TaskService.EXTRA_CONVERSATION).orEmpty()
        val nm = context.getSystemService(NotificationManager::class.java)
        val id = intent.getIntExtra(EXTRA_NOTIFICATION, 0)
        if (text.isEmpty() || threadId.isEmpty()) return null
        if (ConversationOps.of(context).epoch(threadId) != intent.getLongExtra(EXTRA_EPOCH, 0L)) {
            // Under the same number: the field would show its waiting circle for ever, and the text would be lost.
            nm.notify(id, Notification.Builder(context, TaskNotificationChannels.CHANNEL_RESULT).setSmallIcon(DesignR.drawable.ic_notification)
                .setContentTitle(S.taskEngine.resultReplyNotSent).setContentText(S.taskEngine.resultReplyChatGone(text = text))
                .setStyle(Notification.BigTextStyle().bigText(S.taskEngine.resultReplyChatGone(text = text)))
                .privateWhenLocked(context, TaskNotificationChannels.CHANNEL_RESULT, S.taskEngine.resultReplyNotSent).setAutoCancel(true).build())
            return null
        }
        nm.cancel(id)
        return Reply(threadId, text)
    }
}
