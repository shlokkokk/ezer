package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.TaskState

class ReportPolicy(
    private val clock: () -> Long,
    private val progressQuietMs: Long = 90_000L,
) {
    private val lastReportAt = HashMap<String, Long>()

    @Synchronized
    fun shouldReport(event: DeskEvent): Boolean {
        val now = clock()
        return when (event) {
            is DeskEvent.Succeeded, is DeskEvent.Failed -> {
                lastReportAt.remove(event.taskId)
                true
            }
            is DeskEvent.Cancelled -> {
                lastReportAt.remove(event.taskId)
                !event.note.isNullOrBlank()
            }
            is DeskEvent.Progress -> {
                val prev = lastReportAt[event.taskId]
                if (prev != null && now - prev < progressQuietMs) {
                    false
                } else {
                    lastReportAt[event.taskId] = now
                    true
                }
            }
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.NeedsAnswer, is DeskEvent.NeedsAction -> {
                lastReportAt[event.taskId] = now
                true
            }
        }
    }

    companion object {
        fun notifies(event: DeskEvent): Boolean = when (event) {
            is DeskEvent.Succeeded, is DeskEvent.Failed -> true
            is DeskEvent.NeedsAction -> event.kind == ActionKind.Prerequisite
            else -> false
        }

        fun saysEnding(end: TaskState.Terminal): Boolean = end !is TaskState.Cancelled
    }
}
