package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.tool.Verb

data class TurnSnapshot(val step: Int, val maxSteps: Int)

object TurnPolicy {
    const val PROGRESS_CHECK_MIN_STEPS = 10

    val FINAL_VERBS: Set<Verb> = setOf(Verb.EndNotDone)

    fun finalTools(offered: List<ToolSpec>, endNotDoneName: String = Verb.EndNotDone.toolName): List<ToolSpec> =
        offered.filter { it.name == endNotDoneName }

    /**
     * Injects a progress check notice when [maxSteps] >= 10 and used steps
     * reaches 50% or 75% of [maxSteps].
     */
    fun beforeStep(snapshot: TurnSnapshot): String? {
        val max = snapshot.maxSteps
        if (max < PROGRESS_CHECK_MIN_STEPS || max == Int.MAX_VALUE) return null
        val used = snapshot.step - 1
        val half = (max * 0.5).toInt()
        val threeQuarters = (max * 0.75).toInt()
        return when (used) {
            half -> "Progress check ($used/$max steps used): verify you are on track to finish within the remaining steps."
            threeQuarters -> "Progress check ($used/$max steps used): wrap up remaining work carefully and prepare to report the result."
            else -> null
        }
    }

    fun afterEmpty(truncated: Boolean): String =
        if (truncated) {
            "Your previous reply was cut off before completing. Provide a concise final answer or call the next tool."
        } else {
            "Your previous reply was empty. Call the next tool to continue or give a final answer to the user."
        }

    fun leakedToolCall(toolName: String?): String =
        if (!toolName.isNullOrBlank()) {
            "Your previous reply wrote tool call markup for `$toolName` as plain text instead of invoking the tool. Call the tool using the tool-calling interface."
        } else {
            "Your previous reply wrote tool call markup as plain text instead of invoking the tool. Call the tool using the tool-calling interface."
        }

    fun language(expected: ReplyLanguage.Script, actual: ReplyLanguage.Script): String =
        "Your previous reply used $actual script instead of the user's language ($expected). Reply again in the user's language."

    fun followUp(): String =
        "A confirmation grant or user answer is still waiting for follow-up. Complete the pending step or report clearly to the user."

    fun unconfirmed(items: List<String>): String =
        "Some claims are not confirmed by tool output: ${items.joinToString("; ")}. Verify them with a tool or explicitly mark them as unconfirmed."

    fun closeout(reason: Closeout): String = when (reason) {
        Closeout.StepLimit ->
            "Step limit reached. Summarize what you completed and what remains, or call `end_not_done` if the task could not be finished."
        Closeout.Completed ->
            "All planned steps are complete. Provide a concise, grounded final answer to the user."
        Closeout.NoNewData ->
            "Repeated reads returned no new data. Stop reading and report what you found, or call `end_not_done` if the task cannot be completed."
    }

    fun unreadChange(): String =
        "Your last action changed the screen or state. Read the current state before giving your final answer."

    fun endNotDoneAfterChange(): String =
        "A state-changing action already went through earlier. Confirm whether the task is truly not done before stopping."
}

private val Verb.toolName: String
    get() = name.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase()
