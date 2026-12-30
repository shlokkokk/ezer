package com.shlok.ezer.core.engine.frontdesk

/** The tasks as a model reads them, one line each. */
object DeskBoard {
    fun render(views: List<DeskTaskView>): String? = if (views.isEmpty()) null else views.joinToString("\n", transform = ::line)

    private fun line(v: DeskTaskView): String = listOfNotNull("- task_id ${v.taskId}", v.title, phase(v), progress(v), waiting(v.need)).joinToString(" · ")

    private fun phase(v: DeskTaskView): String = when (v.state) {
        DeskTaskPhase.Running -> "running"
        DeskTaskPhase.Queued -> if (v.position == null) "queued" else "queued (position ${v.position})"
        DeskTaskPhase.NeedsYou -> "needs_you"
        DeskTaskPhase.Done -> "done"
        DeskTaskPhase.Failed -> "failed"
        DeskTaskPhase.Cancelled -> "cancelled"
    }

    private fun progress(v: DeskTaskView): String? {
        val underWay = v.state == DeskTaskPhase.Running || v.state == DeskTaskPhase.NeedsYou
        return if (underWay && v.steps.isNotEmpty()) steps(v) else v.line
    }

    private fun steps(v: DeskTaskView): String =
        v.steps.joinToString(" → ", prefix = if (v.stepsBefore == 0) "" else "(${v.stepsBefore} earlier steps) → ", transform = DeskStep::text)

    private fun waiting(need: DeskNeed?): String? = need?.prompt?.let { prompt ->
        val options = need.options.orEmpty()
        "waiting on the user for: $prompt" + if (options.isEmpty()) "" else options.joinToString(" | ", " (options: ", ")")
    }
}
