package com.shlok.ezer.task

import com.shlok.ezer.core.agent.FailureCode
import com.shlok.ezer.core.agent.GuardWhy
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

fun failureText(code: FailureCode): String = when (code) {
    is FailureCode.StepLimit -> S.taskEngine.failStepLimit(most = code.maxSteps)
    FailureCode.CloseoutNoResult -> S.taskEngine.failCloseoutNoResult
    is FailureCode.NoNewData -> S.taskEngine.failNoNewData(count = code.limit)
    FailureCode.NoAnswer -> S.taskEngine.failNoAnswer
    FailureCode.ToolCallAsText -> S.taskEngine.failToolCallAsText
    is FailureCode.NothingDone -> S.taskEngine.failNothingDone(said = code.said)
    is FailureCode.ModelException -> S.taskEngine.failModelException(detail = code.detail)
    is FailureCode.GuardStop -> S.taskEngine.failGuardStop(code = code.code.wire, reason = guardWhy(code.why))
    FailureCode.ModelAuth -> S.taskEngine.failAuth
    FailureCode.IllegalHeader -> S.taskEngine.failIllegalHeader
    FailureCode.QuotaExceeded -> S.taskEngine.failQuota
    FailureCode.ProactiveBudget -> S.taskEngine.failProactiveBudget
    is FailureCode.TaskLimit -> S.taskEngine.failTaskLimit(limit = TokenFormat.tokens(code.limit))
    is FailureCode.ModelNotFound -> {
        val check = (if (code.model.isEmpty()) S.taskEngine.failCheckGeneric else S.taskEngine.failCheckNamed)
        when {
            code.detail.isNotEmpty() && code.model.isNotEmpty() -> S.taskEngine.failNotFoundSaidNamed(model = code.model, detail = code.detail, check = check)
            code.detail.isNotEmpty() -> S.taskEngine.failNotFoundSaid(detail = code.detail, check = check)
            code.model.isEmpty() -> S.taskEngine.failNotFoundGeneric(check = check)
            else -> S.taskEngine.failNotFoundNamed(model = code.model, check = check)
        }
    }
    is FailureCode.ModelNotAvailable -> S.taskEngine.failNotAvailable(model = code.model.ifEmpty { S.taskEngine.failCurrentModel })
    is FailureCode.ToolsUnsupported -> S.taskEngine.failToolsUnsupported(model = code.model.ifEmpty { S.taskEngine.failCurrentModel })
    FailureCode.ContextTooLong -> S.taskEngine.failContextTooLong
    FailureCode.ContentRefused -> S.taskEngine.failContentRefused
    is FailureCode.ReasoningEffortRejected -> S.taskEngine.failEffortRejected(detail = code.detail)
    is FailureCode.ServiceTierRejected ->
        if (code.detail.isEmpty()) S.taskEngine.failTierRejected else S.taskEngine.failTierRejectedDetail(detail = code.detail)
    FailureCode.ModelRateLimited -> S.taskEngine.modelRateLimited
    FailureCode.Network -> S.taskEngine.failNetwork
    FailureCode.ProxyUnreachable -> S.taskEngine.failProxyUnreachable
    FailureCode.ProxyAuthFailed -> S.taskEngine.failProxyAuth
    is FailureCode.Server ->
        code.detail?.let { S.taskEngine.failServerDetail(status = code.status.toString(), detail = it) } ?: S.taskEngine.failServer(status = code.status.toString())
    FailureCode.StreamCut -> S.taskEngine.failStreamCut
    is FailureCode.BadResponse -> {
        val head = if (code.detail.isEmpty()) S.taskEngine.failBadResponseHead
            else S.taskEngine.failBadResponseHeadDetail(detail = code.detail)
        (if (code.inStream) S.taskEngine.failBadResponseStream(problem = head) else S.taskEngine.failBadResponseConfig(problem = head))
    }
    FailureCode.ChatGptLimitReached -> S.taskEngine.failChatgptLimit
    is FailureCode.ChatGptNotEligible ->
        if (code.detail.isEmpty()) S.taskEngine.failChatgptNotEligible else S.taskEngine.failChatgptNotEligibleDetail(detail = code.detail)
    is FailureCode.SignInExpired -> S.taskEngine.failSignInExpired(account = code.account)
    is FailureCode.AccountPlanNotAllowed ->
        if (code.detail.isEmpty()) S.taskEngine.failPlanNotAllowed(account = code.account)
        else S.taskEngine.failPlanNotAllowedDetail(account = code.account, detail = code.detail)
    is FailureCode.ChainFailed -> S.taskEngine.failChain(problem = failureText(code.primary), tries = code.trail.joinToString("; ") { S.taskEngine.failChainLink(model = it.name, result = it.tag.trim()) })
    is FailureCode.GroupUnavailable ->
        if (code.detail.isEmpty()) S.taskEngine.failGroupUnavailable(group = code.group)
        else S.taskEngine.failGroupUnavailableDetail(group = code.group, detail = code.detail)
    is FailureCode.GroupExhausted ->
        if (code.detail.isEmpty()) S.taskEngine.failGroupExhausted(group = code.group)
        else S.taskEngine.failGroupExhaustedDetail(group = code.group, detail = code.detail)
    FailureCode.Cancelled -> S.taskEngine.failCancelled
    FailureCode.Aborted -> S.taskEngine.failAborted
}

private fun guardWhy(why: GuardWhy): String = (when (why) {
        GuardWhy.NoProgressUnresponsive -> S.taskEngine.failGuardUnresponsive
        GuardWhy.NoProgress -> S.taskEngine.failGuardNoProgress
        GuardWhy.Circling -> S.taskEngine.failGuardCircling
        GuardWhy.ReadLoop -> S.taskEngine.failGuardReadLoop
        GuardWhy.TooManyFailures -> S.taskEngine.failGuardFailures
        GuardWhy.SandboxLoop -> S.taskEngine.failGuardSandboxLoop
    })

internal fun localizeTaskFailure(state: TaskState): TaskState {
    if (state !is TaskState.Failed) return state
    val code = state.code ?: return state
    return state.copy(reason = failureText(code))
}
