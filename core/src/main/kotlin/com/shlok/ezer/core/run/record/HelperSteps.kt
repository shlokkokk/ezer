package com.shlok.ezer.core.run.record



/**
 * What a helper task did outside, for the record of the task that started it. Only that goes over: its steps have numbers of their own
 * and would mix with those of the task.
 */
class HelperSteps(private val to: RunSink) : RunSink {
    private val waiting = mutableListOf<RunEvent.Approval>()

    @Synchronized override fun event(e: RunEvent) {
        when (e) {
            is RunEvent.Approval -> if (e.decision == "allowed") waiting += e
            is RunEvent.Confirmation -> if (e.decision == com.shlok.ezer.core.engine.action.PREVIEWED) to.event(e)
            is RunEvent.ToolResult -> {
                val at = waiting.indexOfFirst { it.step == e.step && it.tool == e.tool && it.source == e.source }
                if (at >= 0) waiting.removeAt(at).let { if (Receipt.worked(e)) to.event(it.copy(decision = DONE)) }
            }
            else -> Unit
        }
    }

    companion object {
        const val DONE = "done_by_helper"
    }
}
