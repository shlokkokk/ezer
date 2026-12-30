package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.TaskState

/** Decides what the user is told. Steps are told only after a while without news, everything else always. */
class ReportPolicy(private val clock: () -> Long, private val progressQuietMs: Long = 90_000) {
    private val lastNews = HashMap<String, Long>()

    /** Asking counts as telling: call it only when the event is told if the answer is yes. */
    @Synchronized fun shouldReport(event: DeskEvent): Boolean = when (event) {
        is DeskEvent.Succeeded, is DeskEvent.Failed -> true.also { lastNews.remove(event.taskId) }
        is DeskEvent.Cancelled -> (event.note != null).also { lastNews.remove(event.taskId) }
        else -> {
            val now = clock()
            val quiet = event is DeskEvent.Progress && lastNews[event.taskId]?.let { now - it < progressQuietMs } == true
            if (!quiet) lastNews[event.taskId] = now
            !quiet
        }
    }

    companion object {
        /** What is worth a notification while the user is elsewhere. Questions have their own. */
        fun notifies(event: DeskEvent): Boolean = when (event) {
            is DeskEvent.Succeeded, is DeskEvent.Failed -> true
            is DeskEvent.NeedsAction -> event.kind == ActionKind.Prerequisite
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress, is DeskEvent.NeedsAnswer, is DeskEvent.Cancelled -> false
        }

        /** The user stopped it themselves, so they know. */
        fun saysEnding(end: TaskState.Terminal): Boolean = end != TaskState.Cancelled
    }
}
