package com.shlok.ezer.core.engine.frontdesk

object DeskBoard {
    fun render(views: List<DeskTaskView>): String? {
        if (views.isEmpty()) return null
        return views.joinToString("\n") { v ->
            val phase = when (v.state) {
                DeskTaskPhase.Running -> "running"
                DeskTaskPhase.Queued -> "queued"
                DeskTaskPhase.NeedsYou -> "needs_you"
                DeskTaskPhase.Done -> "done"
                DeskTaskPhase.Failed -> "failed"
                DeskTaskPhase.Cancelled -> "cancelled"
            }
            val pos = v.position?.let { " (position $it)" }.orEmpty()
            val detail = when {
                v.need != null -> " - waiting: ${v.need.prompt}"
                !v.line.isNullOrBlank() -> " - ${v.line}"
                else -> ""
            }
            "- task_id ${v.taskId} · ${v.title} · $phase$pos$detail"
        }
    }
}
