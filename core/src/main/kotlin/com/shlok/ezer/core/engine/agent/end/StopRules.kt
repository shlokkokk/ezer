package com.shlok.ezer.core.engine.agent.end

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.FailureCode
import com.shlok.ezer.core.agent.GuardWhy
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.loop.Closeout
import com.shlok.ezer.core.engine.agent.progress.NewDataTracker
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.tool.Outcome
import kotlinx.serialization.json.JsonPrimitive

/** What ends a task before its answer, and with which reason. */
internal object StopRules {
    private const val SAID_CHARS = 300

    /** Null: the task goes on. */
    fun afterAction(outcome: Outcome?, stop: GuardVerdict?): TaskState? = gaveUp(outcome) ?: stop?.let(::guard)
    fun afterFinalTurn(outcome: Outcome?, maxSteps: Int): TaskState = gaveUp(outcome) ?: stepLimit(maxSteps)

    private fun gaveUp(outcome: Outcome?) = (outcome as? Outcome.Failure)?.let { TaskState.Failed(it.message, FailKind.GaveUp) }

    fun stepLimit(maxSteps: Int): TaskState.Failed = FailureTexts.failed(FailureCode.StepLimit(maxSteps), FailKind.StepLimit)
    fun noAnswer(): TaskState.Failed = FailureTexts.failed(FailureCode.NoAnswer, FailKind.Model)
    fun nothingDone(said: String): TaskState.Failed = FailureTexts.failed(FailureCode.NothingDone(said.trim().takeWhole(SAID_CHARS)), FailKind.Model)
    fun toolCallAsText(): TaskState.Failed = FailureTexts.failed(FailureCode.ToolCallAsText, FailKind.Model)

    fun closeoutFailed(reason: Closeout, maxSteps: Int): TaskState.Failed = when (reason) {
        Closeout.StepLimit -> stepLimit(maxSteps)
        Closeout.NoNewData -> FailureTexts.failed(FailureCode.NoNewData(NewDataTracker.LIMIT), FailKind.Guard)
        Closeout.Completed -> FailureTexts.failed(FailureCode.CloseoutNoResult, FailKind.Model)
    }

    fun modelFailed(e: Throwable): TaskState.Failed {
        val code = if (e is ModelError) failureOf(e) else FailureCode.ModelException(e.message ?: e::class.simpleName.orEmpty())
        val limit = e is ModelError.ProactiveBudgetExceeded || e is ModelError.TaskLimitReached
        return FailureTexts.failed(code, if (limit) FailKind.TokenLimit else FailKind.Model)
    }

    fun guard(v: GuardVerdict): TaskState.Failed {
        val unseen = v.evidence["treeBlind"] == JsonPrimitive(true)
        val why = when (v.code) {
            GuardCode.NoProgress -> if (unseen) GuardWhy.NoProgressUnresponsive else GuardWhy.NoProgress
            GuardCode.SameState, GuardCode.StateCycle, GuardCode.NoNewState -> GuardWhy.Circling
            GuardCode.ReadLoop -> GuardWhy.ReadLoop
            GuardCode.TooManyFailures -> GuardWhy.TooManyFailures
            GuardCode.SandboxLoop -> GuardWhy.SandboxLoop
        }
        return FailureTexts.failed(FailureCode.GuardStop(v.code, why), FailKind.Guard)
    }
}
