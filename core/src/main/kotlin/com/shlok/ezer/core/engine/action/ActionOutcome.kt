package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject

/** Whether a step was made. [Maybe]: it was started, and nobody knows how it ended. */
enum class Happened { No, Yes, Maybe }

/** How a step ended. */
sealed interface ActionOutcome {
    /** What the guards had against it before it ran. */
    val before: List<GuardVerdict>

    /**
     * It was decided against the step, or what it brought was thrown away afterwards. [hit]: what it would have done.
     * [happened] is true to the facts: an app can turn out to be off limits only because a step led there.
     */
    data class Refused(
        val code: String, val content: JsonObject, override val before: List<GuardVerdict>, val hit: Irreversible? = null, val happened: Happened = Happened.No,
    ) : ActionOutcome

    /** The tool gave an answer, good or bad. [content] is that answer in the words the model gets. */
    data class Ran(
        val exec: ToolExecution, override val before: List<GuardVerdict>, val after: List<GuardVerdict>, val content: JsonObject,
        val durationMs: Long, val shotId: Int? = null, val picture: ByteArray? = null, val seen: ScreenSnapshot? = null,
    ) : ActionOutcome {
        val verdicts: List<GuardVerdict> get() = before + after
    }

    /** The task was stopped while the step waited for the user. */
    data class Cancelled(override val before: List<GuardVerdict>) : ActionOutcome
}

/** The answer as a tool would give it, for callers that only pass it on. */
fun ActionOutcome.execution(): ToolExecution = when (this) {
    is ActionOutcome.Ran -> exec
    is ActionOutcome.Refused -> ToolExecution(content)
    is ActionOutcome.Cancelled -> ToolExecution(Refusals.cancelled())
}

/** What only the caller of a step can do: ask the user, and put the answer in words. */
interface FollowUp {
    /** Finishes a step that only the user can finish, such as a question. Null when the task was stopped meanwhile. */
    suspend fun resolve(exec: ToolExecution): ToolExecution? = exec

    /** The answer for the model, together with what the guards say. */
    suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>): Presented = Presented(exec, exec.content)

    fun refused(content: JsonObject) {}

    /**
     * Shows the owner a card about the step. `ok` in the answer is their yes. Null when nobody can be asked here.
     * [byMode]: only asked because the owner wants to be asked first.
     */
    suspend fun approve(request: ConfirmationRequest, taskWide: Boolean = false, byMode: Boolean = false): ToolExecution? = null

    companion object {
        val NONE: FollowUp = object : FollowUp {}
    }
}

data class Presented(val exec: ToolExecution, val content: JsonObject)
