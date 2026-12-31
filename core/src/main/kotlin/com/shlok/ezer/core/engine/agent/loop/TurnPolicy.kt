package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.engine.agent.progress.NewDataTracker
import com.shlok.ezer.core.engine.agent.say.ReplyLanguage
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.tool.Verb

/** A few words from the app to the model. [source]: what they are about. */
internal data class Notice(val source: String, val text: String)
internal data class TurnSnapshot(val step: Int, val maxSteps: Int)

internal val ANSWER_OR_FAILURE: String get() = Feedback["answer_or_failure"]

/** Why the model gets one last turn, for its answer only. */
internal enum class Closeout { StepLimit, Completed, NoNewData }

/** What the app says to the model between its turns. */
internal object TurnPolicy {
    val FINAL_VERBS = setOf(Verb.EndNotDone)
    private const val SHORT_TASK = 10

    private fun notice(source: String, text: String, vararg vars: Pair<String, Any?>) = Notice(Feedback[source], Feedback.format(text, *vars))

    /** After half and after three quarters of the steps. */
    fun beforeStep(s: TurnSnapshot): Notice? {
        val used = s.step - 1
        if (s.maxSteps < SHORT_TASK || (used != s.maxSteps / 2 && used != (s.maxSteps * 3L / 4).toInt())) return null
        return notice("progress_source", "progress_check", "used" to used, "max" to s.maxSteps, "answer_or_failure" to ANSWER_OR_FAILURE)
    }

    /** Once. A second empty reply ends the task. */
    fun afterEmpty(already: Boolean, truncated: Boolean): Notice? = if (already) null else notice("nudge_source", if (truncated) "truncated_reply" else "empty_reply")

    fun unconfirmed(gaps: List<String>, objections: List<String> = emptyList()): Notice {
        fun listed(text: String, name: String, items: List<String>) = if (items.isEmpty()) null else Feedback.format(text, name to items.joinToString("\n") { "- $it" })
        val findings = listOfNotNull(listed("unconfirmed_gaps", "items", gaps), listed("unconfirmed_objection", "reasons", objections))
        return notice("unconfirmed_source", "unconfirmed_nudge", "findings" to findings.joinToString("\n"))
    }

    fun language(m: ReplyLanguage.Mismatch): Notice = notice("language_source", "language_nudge", "answer" to m.answer.display, "user" to m.user.display)
    fun leakedToolCall(tool: String): Notice = notice("leaked_call_source", "leaked_call_nudge", "tool" to tool)
    fun nothingDone(): Notice = notice("nothing_done_source", "nothing_done_nudge")
    fun followUp(what: String): Notice = notice("followup_source", "followup_nudge", "what" to what)
    fun finalTurn(): Notice = notice("final_source", "final_turn")

    fun closeout(reason: Closeout, progress: RunProgress.Task? = null): Notice {
        val soFar = progress?.display.orEmpty().let { if (it.isBlank()) "" else "\nLatest confirmed progress: $it" }
        return when (reason) {
            Closeout.StepLimit -> finalTurn()
            Closeout.Completed -> notice("closeout_source", "completed_closeout", "progress" to soFar)
            Closeout.NoNewData -> notice("closeout_source", "no_new_data_closeout", "count" to NewDataTracker.LIMIT, "progress" to soFar)
        }
    }

    fun finalTools(specs: List<ToolSpec>, verbOf: (String) -> Verb?): List<ToolSpec> = specs.filter { verbOf(it.name) in FINAL_VERBS }
}
