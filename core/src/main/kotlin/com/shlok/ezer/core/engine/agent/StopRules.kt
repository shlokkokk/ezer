package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.engine.safety.guard.GuardCode
import com.shlok.ezer.core.engine.safety.guard.GuardVerdict
import com.shlok.ezer.core.tool.Outcome

enum class Closeout {
    StepLimit,
    Completed,
    NoNewData,
}

object StopRules {
    fun modelFailed(e: Throwable): TaskState.Failed {
        if (e is ModelError) {
            val code = FailureTexts.fromModelError(e)
            val kind = when (e) {
                is ModelError.ProactiveBudgetExceeded, is ModelError.TaskLimitReached -> FailKind.TokenLimit
                else -> FailKind.Model
            }
            return TaskState.Failed(FailureTexts.fallback(code), kind, code)
        }
        val detail = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "unknown error"
        val code = FailureCode.ModelException(detail)
        return TaskState.Failed(FailureTexts.fallback(code), FailKind.Model, code)
    }

    fun afterAction(outcome: Outcome?, guardStop: GuardVerdict?): TaskState.Failed? {
        if (outcome is Outcome.Failure) {
            val msg = outcome.message.ifBlank { "Task could not be completed." }
            return TaskState.Failed(msg, FailKind.GaveUp, null)
        }
        return guardStop?.let(::guard)
    }

    fun afterFinalTurn(closeout: Closeout, maxSteps: Int, noNewDataLimit: Int = NewDataTracker.LIMIT): TaskState.Failed =
        when (closeout) {
            Closeout.StepLimit -> stepLimit(maxSteps)
            Closeout.Completed -> closeoutNoResult()
            Closeout.NoNewData -> noNewData(noNewDataLimit)
        }

    fun stepLimit(maxSteps: Int): TaskState.Failed {
        val code = FailureCode.StepLimit(maxSteps)
        return TaskState.Failed(FailureTexts.fallback(code), FailKind.StepLimit, code)
    }

    fun closeoutNoResult(): TaskState.Failed {
        val code = FailureCode.CloseoutNoResult
        return TaskState.Failed(FailureTexts.fallback(code), FailKind.Model, code)
    }

    fun noNewData(limit: Int = NewDataTracker.LIMIT): TaskState.Failed {
        val code = FailureCode.NoNewData(limit)
        return TaskState.Failed(FailureTexts.fallback(code), FailKind.Guard, code)
    }

    fun noAnswer(): TaskState.Failed {
        val code = FailureCode.NoAnswer
        return TaskState.Failed(FailureTexts.fallback(code), FailKind.Model, code)
    }

    fun toolCallAsText(): TaskState.Failed {
        val code = FailureCode.ToolCallAsText
        return TaskState.Failed(FailureTexts.fallback(code), FailKind.Model, code)
    }

    fun guard(verdict: GuardVerdict): TaskState.Failed {
        val why = when (verdict.code) {
            GuardCode.NoProgress -> {
                val unresponsive = verdict.evidence["treeBlind"]?.toString() == "true"
                if (unresponsive) GuardWhy.NoProgressUnresponsive else GuardWhy.NoProgress
            }
            GuardCode.SameState, GuardCode.StateCycle -> GuardWhy.Circling
            GuardCode.NoNewState -> GuardWhy.NoProgress
            GuardCode.ReadLoop -> GuardWhy.ReadLoop
            GuardCode.TooManyFailures -> GuardWhy.TooManyFailures
            GuardCode.SandboxLoop -> GuardWhy.SandboxLoop
        }
        val code = FailureCode.GuardStop(verdict.code, why)
        return TaskState.Failed(FailureTexts.fallback(code), FailKind.Guard, code)
    }
}
