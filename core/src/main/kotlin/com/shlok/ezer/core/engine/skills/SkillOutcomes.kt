package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.progress.LearnGate
import kotlinx.serialization.Serializable

enum class SkillResult {
    verified,
    unverified,
    failed,
    verifier_rejected,
    unreviewed,
}

@Serializable
data class SkillNote(
    val text: String,
    val draftId: String? = null,
    val suspended: String? = null,
    val route: String? = null,
)

object SkillOutcomes {
    const val KEEP = 5
    const val VERIFIER_REJECTED_MARK = "Verification failed"

    private const val WINDOW = 3
    private const val BAD_IN_WINDOW = 2

    fun record(s: PersonalSkill, r: SkillResult, followed: Boolean): PersonalSkill {
        val updated = (s.outcomes + r.name).takeLast(KEEP)
        val lastFollowedRejected = followed && r == SkillResult.verifier_rejected
        val nextStatus = when {
            s.status == SkillStatus.trial && r == SkillResult.verified -> SkillStatus.active
            shouldSuspend(updated, lastFollowedRejected) -> SkillStatus.suspended
            else -> s.status
        }
        return s.copy(status = nextStatus, outcomes = updated)
    }

    fun shouldSuspend(all: List<String>, lastFollowedRejected: Boolean): Boolean {
        if (lastFollowedRejected) return true
        val recent = all.filter { it != SkillResult.unreviewed.name }.takeLast(WINDOW)
        return recent.count { it != SkillResult.verified.name } >= BAD_IN_WINDOW
    }

    fun resultOf(end: TaskState, outcome: RunOutcome): SkillResult? = when (end) {
        is TaskState.Succeeded -> when {
            outcome == RunOutcome.Partial || outcome == RunOutcome.NotPossible -> SkillResult.failed
            end.unconfirmed.isNotEmpty() -> SkillResult.verifier_rejected
            outcome == RunOutcome.Unknown -> SkillResult.unreviewed
            LearnGate.done(end, outcome) -> SkillResult.verified
            else -> SkillResult.unverified
        }
        is TaskState.Failed -> when {
            end.reason.contains(VERIFIER_REJECTED_MARK) -> SkillResult.verifier_rejected
            end.kind == FailKind.GaveUp || end.kind == FailKind.StepLimit -> SkillResult.failed
            else -> SkillResult.unreviewed
        }
        else -> null
    }
}
