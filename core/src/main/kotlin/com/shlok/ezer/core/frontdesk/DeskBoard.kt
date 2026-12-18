package com.shlok.ezer.core.frontdesk

object DeskBoard {
    
    fun render(views: List<DeskTaskView>): String? = views.takeIf { it.isNotEmpty() }?.joinToString("\n") { view ->
        val state = when (view.state) {
            DeskTaskPhase.Queued -> view.position?.let { "queued (position $it)" } ?: "queued"
            else -> word(view.state)
        }
        listOfNotNull("- task_id ${view.taskId}", view.title, state, progress(view), need(view.need)).joinToString(" · ")
    }

    
    private fun need(need: DeskNeed?): String? {
        val prompt = need?.prompt ?: return null
        val options = need.options?.takeIf { it.isNotEmpty() }?.joinToString(" | ", " (options: ", ")").orEmpty()
        return "waiting on the user for: $prompt$options"
    }

    
    private fun progress(view: DeskTaskView): String? = when (view.state) {
        DeskTaskPhase.Running, DeskTaskPhase.NeedsYou -> view.steps.takeIf { it.isNotEmpty() }?.joinToString(" → ") { it.text } ?: view.line
        else -> view.line
    }

    private fun word(phase: DeskTaskPhase): String = when (phase) {
        DeskTaskPhase.Running -> "running"
        DeskTaskPhase.Queued -> "queued"
        DeskTaskPhase.NeedsYou -> "needs_you"
        DeskTaskPhase.Done -> "done"
        DeskTaskPhase.Failed -> "failed"
        DeskTaskPhase.Cancelled -> "cancelled"
    }
}
