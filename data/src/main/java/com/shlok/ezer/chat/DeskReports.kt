package com.shlok.ezer.chat

import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.core.agent.GeneratedVideo
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.frontdesk.DeskEvent
import com.shlok.ezer.core.engine.frontdesk.DeskReport
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.i18n.deskEventLine
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data

data class TaskOutput(
    val files: List<SharedFile> = emptyList(),
    val miniapps: List<MiniAppMark> = emptyList(),
    val photos: List<GeneratedPhoto> = emptyList(),
    val videos: List<GeneratedVideo> = emptyList(),
)

/** What a desk report says in the chat, and what the task behind it produced. */
object DeskReports {
    const val STATUS = DeskTurn.REPORT_STATUS

    fun rowText(report: DeskReport): String? = when (val event = report.event) {
        is DeskEvent.Succeeded -> event.answer.trim().ifBlank { S.data.deskReportLine(title = report.title, result = line(event)) }
        is DeskEvent.Cancelled -> event.note ?: S.data.deskReportLine(title = report.title, result = line(event))
        is DeskEvent.Failed -> listOfNotNull(S.data.deskReportLine(title = report.title, result = line(event)), event.progress).joinToString("\n")
        else -> null
    }


    fun taskOutput(conversations: ConversationStore, taskId: String): TaskOutput =
        runCatching { conversations.records(taskId).lastOrNull() }.getOrNull()
            ?.let { (turn, files) -> TaskOutput(files, turn.miniapps, turn.photos, turn.videos) } ?: TaskOutput()


    fun line(event: DeskEvent): String = deskEventLine(event)
}
