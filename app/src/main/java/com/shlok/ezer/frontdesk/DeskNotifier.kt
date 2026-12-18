package com.shlok.ezer.frontdesk

import com.shlok.ezer.diag.EzerLog
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.shlok.ezer.R
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.cap.sandbox.SharedFile
import com.shlok.ezer.core.agent.DeskTurn
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.core.agent.GeneratedVideo
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.frontdesk.ActionKind
import com.shlok.ezer.core.frontdesk.DeskEvent
import com.shlok.ezer.core.frontdesk.DeskReport
import com.shlok.ezer.core.frontdesk.DeskSink
import com.shlok.ezer.core.frontdesk.ReportPolicy
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.trPlural
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.ui.MarkdownModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

data class TaskOutput(
    val files: List<SharedFile> = emptyList(),
    val miniapps: List<MiniAppMark> = emptyList(),
    val photos: List<GeneratedPhoto> = emptyList(),
    val videos: List<GeneratedVideo> = emptyList(),
)

data class DeskNotice(val conversationId: String, val title: String, val text: String, val needsYou: Boolean)

class DeskNotifier(
    private val conversations: ConversationStore,
    private val notify: (DeskNotice) -> Unit,
) : DeskSink {
    override suspend fun record(conversationId: String, report: DeskReport) {
        val event = report.event
        if (event is DeskEvent.Queued) return
        val line = line(event)
        val outcome = rowText(report)
        if (outcome != null) withContext(Dispatchers.IO) {
            val output = taskOutput(conversations, event.taskId)
            conversations.append(conversationId, Turn(userText = "", outcome = outcome, status = STATUS,
                runId = DeskTurn.RUN_PREFIX + UUID.randomUUID(), deskTasks = listOf(event.taskId), miniapps = output.miniapps,
                photos = output.photos, videos = output.videos), output.files)
        }
        if (!ReportPolicy.notifies(event)) return
        val needsYou = event is DeskEvent.NeedsAnswer || event is DeskEvent.NeedsAction
        val text = MarkdownModel.toPlainText(line).ifBlank { line }
        notify(DeskNotice(conversationId, report.title, text, needsYou))
    }

    companion object {
        
        const val STATUS = DeskTurn.REPORT_STATUS
        private const val TAG = "EzerDesk"

        
        fun rowText(report: DeskReport): String? = when (val event = report.event) {
            is DeskEvent.Succeeded -> event.answer.trim().ifBlank { tr(R.string.desk_report_line, report.title, line(event)) }
            is DeskEvent.Cancelled -> event.note ?: tr(R.string.desk_report_line, report.title, line(event))
            is DeskEvent.Failed -> listOfNotNull(tr(R.string.desk_report_line, report.title, line(event)), event.progress).joinToString("\n")
            else -> null
        }

        
        fun taskOutput(conversations: ConversationStore, taskId: String): TaskOutput =
            runCatching { conversations.records(taskId).lastOrNull() }.getOrNull()
                ?.let { (turn, files) -> TaskOutput(files, turn.miniapps, turn.photos, turn.videos) } ?: TaskOutput()

        
        fun line(event: DeskEvent): String = when (event) {
            is DeskEvent.Started -> tr(R.string.desk_report_started)
            is DeskEvent.Queued -> trPlural(R.plurals.queue_ahead, event.position)
            is DeskEvent.Progress -> event.line
            is DeskEvent.NeedsAnswer -> tr(R.string.desk_report_needs_answer, event.prompt)
            is DeskEvent.NeedsAction -> tr(when (event.kind) {
                ActionKind.Confirm -> R.string.desk_report_needs_confirm
                ActionKind.Takeover -> R.string.desk_report_needs_takeover
                ActionKind.Prerequisite -> R.string.desk_report_needs_prerequisite
            })
            is DeskEvent.Succeeded -> tr(R.string.desk_report_succeeded, event.answer)
            is DeskEvent.Failed -> tr(R.string.desk_report_failed, event.reason)
            is DeskEvent.Cancelled -> tr(R.string.desk_report_cancelled)
        }

        
        fun post(context: Context, notice: DeskNotice) {
            try {
                TaskService.ensureChannels(context)
                val channel = if (notice.needsYou) TaskService.CHANNEL_ATTENTION else TaskService.CHANNEL_RESULT
                context.getSystemService(NotificationManager::class.java).notify(TaskService.nextResultId(),
                    Notification.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(notice.title)
                        .setContentText(notice.text)
                        .setStyle(Notification.BigTextStyle().bigText(notice.text))
                        .setContentIntent(TaskService.openApp(context, notice.conversationId))
                        .setAutoCancel(true)
                        .build())
            } catch (e: Exception) {
                EzerLog.w(TAG, "could not post desk notice", e)
            }
        }
    }
}
