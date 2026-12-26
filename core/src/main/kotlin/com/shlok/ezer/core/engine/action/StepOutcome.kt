package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject

/** Whether the step was made. [Maybe]: it was started and nobody knows how it ended. */
enum class Happened { No, Yes, Maybe }

/** How a call through the entry ended. [happened] is always true to the facts, also when the answer is a refusal. */
sealed interface StepOutcome {
    val before: List<GuardVerdict>
    val happened: Happened

    /**
     * A decision against the step, or its result was thrown away afterwards. [hit] is what it would have done. Null only when the app,
     * the user's own hands or a guard stopped it, whatever it was.
     */
    class Refused(
        val code: String, val content: JsonObject, override val before: List<GuardVerdict>, val hit: Irreversible? = null,
        override val happened: Happened = Happened.No,
    ) : StepOutcome

    /** The tool gave an answer, good or bad. [Happened.No]: only an explanation why it could not be done like this. */
    class Ran(
        val exec: ToolExecution, override val before: List<GuardVerdict>, val after: List<GuardVerdict>, val content: JsonObject,
        val durationMs: Long, val shotId: Int?, val picture: ByteArray?, val seen: ScreenSnapshot?, override val happened: Happened,
    ) : StepOutcome {
        val verdicts: List<GuardVerdict> get() = before + after
    }

    /** The task was stopped. The step was not made. */
    class Cancelled(override val before: List<GuardVerdict>, override val happened: Happened = Happened.No) : StepOutcome
}

/** The answer as a tool would give it, for callers that only pass it on. */
fun StepOutcome.execution(): ToolExecution = when (this) {
    is StepOutcome.Ran -> exec
    is StepOutcome.Refused -> ToolExecution(content)
    is StepOutcome.Cancelled -> ToolExecution(StepWords.cancelled())
}
