package com.shlok.ezer.core.agent

import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.tool.Outcome
import kotlinx.serialization.json.JsonPrimitive

internal object StopRules {
    
    fun afterAction(outcome: Outcome?, stop: GuardVerdict?): TaskState? = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stop?.let(::guard)
    }

    
    fun afterFinalTurn(outcome: Outcome?, maxSteps: Int): TaskState = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stepLimit(maxSteps)
    }

    fun stepLimit(maxSteps: Int) = FailureTexts.failed(FailureCode.StepLimit(maxSteps), FailKind.StepLimit)

    
    fun closeoutFailed(reason: Closeout, maxSteps: Int): TaskState.Failed = when (reason) {
        Closeout.StepLimit -> stepLimit(maxSteps)
        Closeout.Completed -> FailureTexts.failed(FailureCode.CloseoutNoResult, FailKind.Model)
        Closeout.NoNewData -> FailureTexts.failed(FailureCode.NoNewData(NewDataTracker.LIMIT), FailKind.Guard)
    }

    
    fun noAnswer() = FailureTexts.failed(FailureCode.NoAnswer, FailKind.Model)

    
    fun nothingDone(said: String) = FailureTexts.failed(FailureCode.NothingDone(said.trim().takeWhole(300)), FailKind.Model)
    fun toolCallAsText() = FailureTexts.failed(FailureCode.ToolCallAsText, FailKind.Model)

    
    fun modelFailed(e: Throwable): TaskState.Failed = when (e) {
        is ModelError.ProactiveBudgetExceeded, is ModelError.TaskLimitReached ->
            FailureTexts.failed(FailureCode.of(e), FailKind.TokenLimit)
        is ModelError -> FailureTexts.failed(FailureCode.of(e), FailKind.Model)
        else -> FailureTexts.failed(FailureCode.ModelException(e.message ?: e::class.simpleName.orEmpty()), FailKind.Model)
    }

    fun guard(v: GuardVerdict): TaskState.Failed {
        val why = when (v.code) {
            GuardCode.NoProgress -> if (v.evidence["treeBlind"] == JsonPrimitive(true)) GuardWhy.NoProgressUnresponsive else GuardWhy.NoProgress
            GuardCode.SameState, GuardCode.StateCycle, GuardCode.NoNewState -> GuardWhy.Circling
            GuardCode.ReadLoop -> GuardWhy.ReadLoop
            GuardCode.TooManyFailures -> GuardWhy.TooManyFailures
            GuardCode.SandboxLoop -> GuardWhy.SandboxLoop
        }
        return FailureTexts.failed(FailureCode.GuardStop(v.code, why), FailKind.Guard)
    }
}
