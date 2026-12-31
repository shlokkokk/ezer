package com.shlok.ezer.core.agent

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure
import com.shlok.ezer.core.safety.guard.GuardCode

sealed interface FailureCode {
    data class StepLimit(val maxSteps: Int) : FailureCode
    
    data object CloseoutNoResult : FailureCode
    data class NoNewData(val limit: Int) : FailureCode
    data object NoAnswer : FailureCode
    data object ToolCallAsText : FailureCode
    /** The model only talked. [said]: what it wrote. */
    data class NothingDone(val said: String) : FailureCode
    
    data class ModelException(val detail: String) : FailureCode
    
    data class GuardStop(val code: GuardCode, val why: GuardWhy) : FailureCode

    data object ModelAuth : FailureCode
    data object IllegalHeader : FailureCode
    data object QuotaExceeded : FailureCode
    data object ProactiveBudget : FailureCode
    data class TaskLimit(val limit: Long) : FailureCode
    
    data class ModelNotFound(val model: String, val detail: String) : FailureCode
    data class ModelNotAvailable(val model: String) : FailureCode
    data class ToolsUnsupported(val model: String) : FailureCode
    data object ContextTooLong : FailureCode
    data object ContentRefused : FailureCode
    data class ReasoningEffortRejected(val detail: String) : FailureCode
    data class ServiceTierRejected(val detail: String) : FailureCode
    data object ModelRateLimited : FailureCode
    data object Network : FailureCode
    data object ProxyUnreachable : FailureCode
    data object ProxyAuthFailed : FailureCode
    
    data class Server(val status: Int, val detail: String?) : FailureCode
    data object StreamCut : FailureCode
    
    data class BadResponse(val detail: String, val inStream: Boolean) : FailureCode
    data object ChatGptLimitReached : FailureCode
    data class ChatGptNotEligible(val detail: String) : FailureCode
    data class SignInExpired(val account: String) : FailureCode
    data class AccountPlanNotAllowed(val account: String, val detail: String) : FailureCode
    
    data class ChainFailed(val primary: FailureCode, val trail: List<ChainLink>) : FailureCode
    data class GroupUnavailable(val group: String, val detail: String) : FailureCode
    data class GroupExhausted(val group: String, val detail: String) : FailureCode

    
    data object Cancelled : FailureCode
    data object Aborted : FailureCode

    companion object {
        
        fun of(e: ModelError): FailureCode = when (e) {
            is ModelError.Auth -> ModelAuth
            is ModelError.IllegalHeader -> IllegalHeader
            is ModelError.QuotaExceeded -> QuotaExceeded
            is ModelError.ProactiveBudgetExceeded -> ProactiveBudget
            is ModelError.TaskLimitReached -> TaskLimit(e.limit)
            is ModelError.ModelNotFound -> ModelNotFound(e.model, if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.ModelNotAvailable -> ModelNotAvailable(e.model)
            is ModelError.ToolsUnsupported -> ToolsUnsupported(e.model)
            is ModelError.ContextTooLong -> ContextTooLong
            is ModelError.ContentRefused -> ContentRefused
            is ModelError.ReasoningEffortRejected -> ReasoningEffortRejected(quoted(e.detail))
            is ModelError.ServiceTierRejected -> ServiceTierRejected(if (e.detail.isBlank()) "" else quoted(e.detail))
            is ModelError.RateLimited -> ModelRateLimited
            is ModelError.Network -> Network
            is ModelError.Proxy -> when (e.failure) {
                ProxyFailure.Unreachable -> ProxyUnreachable
                ProxyFailure.AuthFailed -> ProxyAuthFailed
            }
            is ModelError.Server -> Server(e.status, safeServerDetail(e.detail))
            is ModelError.StreamCut -> StreamCut
            is ModelError.BadResponse -> BadResponse(e.detail, e.inStream)
            is ModelError.ChatGptLimitReached -> ChatGptLimitReached
            is ModelError.ChatGptNotEligible -> ChatGptNotEligible(if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.SignInExpired -> SignInExpired(e.account)
            is ModelError.AccountPlanNotAllowed -> AccountPlanNotAllowed(e.account, if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.ChainFailed -> ChainFailed(of(e.primary), e.entries.map { (name, err) ->
                ChainLink(name, chainErrorTag(err), err.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(80))
            })
            is ModelError.GroupUnavailable -> GroupUnavailable(e.group, e.detail)
            is ModelError.GroupExhausted -> GroupExhausted(e.group, e.detail)
        }
    }
}

data class ChainLink(val name: String, val tag: String, val summary: String)

enum class GuardWhy { NoProgressUnresponsive, NoProgress, Circling, ReadLoop, TooManyFailures, SandboxLoop }

object FailureTexts {
    @Volatile var localized: ((FailureCode) -> String)? = null

    fun text(code: FailureCode): String = localized?.invoke(code) ?: fallback(code)

    
    fun failed(code: FailureCode, kind: FailKind): TaskState.Failed = TaskState.Failed(text(code), kind, code)

    
    fun fallback(code: FailureCode): String = when (code) {
        is FailureCode.StepLimit -> "Reached the step limit of ${code.maxSteps} steps; the task was not finished."
        FailureCode.CloseoutNoResult -> "The task steps were completed, but the model did not return a result."
        is FailureCode.NoNewData -> "No new data was read ${code.limit} times in a row, so the task stopped."
        FailureCode.NoAnswer -> "The model stopped acting without giving an answer."
        FailureCode.ToolCallAsText -> "The server did not recognize the model's tool call and returned it as plain text, so it could not run."
        is FailureCode.NothingDone -> "Nothing was done: the model only wrote an answer. It said: “${code.said}”"
        is FailureCode.ModelException -> "Model call error: ${code.detail}"
        is FailureCode.GuardStop -> "Safely stopped (${code.code.wire}): ${guardWhy(code.why)}."
        FailureCode.ModelAuth -> "The model service rejected the request: the API key is invalid or lacks permission. Check in Settings that the API key is correct and allowed to use this model."
        FailureCode.IllegalHeader -> "The API key contains unusable characters. In Settings › Models, paste only the key itself, without notes, line breaks or emoji."
        FailureCode.QuotaExceeded -> "The model account quota is used up. Check the balance or plan with your provider."
        FailureCode.ProactiveBudget -> "Proactive features reached today's budget limit. They resume automatically when the local date changes."
        is FailureCode.TaskLimit -> "Stopped: this task used the ${code.limit} tokens allowed for one task."
        is FailureCode.ModelNotFound -> {
            val check = if (code.model.isEmpty()) "Check the model name and Base URL in Settings › Models."
                else "Go to Settings › Models and check the model name (use the full model ID, for example a Gemini model looks like gemini-flash-latest) or switch to the matching preset."
            when {
                code.detail.isNotEmpty() ->
                    (if (code.model.isEmpty()) "" else "Calling model \"${code.model}\": ") +
                        "the server replied: ${code.detail}. The model name may be wrong, or the service may be temporarily unavailable. $check"
                code.model.isEmpty() -> "Model not found. $check"
                else -> "Model \"${code.model}\" does not exist at this provider. $check"
            }
        }
        is FailureCode.ModelNotAvailable ->
            "Model \"${code.model.ifEmpty { "current model" }}\" is not enabled for this account or you lack permission. Pick another model in Settings › Models, or enable it in the provider console."
        is FailureCode.ToolsUnsupported ->
            "Model \"${code.model.ifEmpty { "current model" }}\" does not support tool calls, and Ezer needs tools to work. Pick a model with tool calling in Settings › Models."
        FailureCode.ContextTooLong -> "The conversation exceeds the model's context length. Use a model with a longer context, or split the task into smaller parts."
        FailureCode.ContentRefused -> "The model refused to process this content. Rephrase the task or try another model."
        is FailureCode.ReasoningEffortRejected ->
            "The model does not accept the selected reasoning effort. The server replied: ${code.detail}. In Settings › Models, set reasoning effort to default or a level the server supports."
        is FailureCode.ServiceTierRejected ->
            "OpenAI does not accept the selected response speed. " +
                (if (code.detail.isEmpty()) "" else "The server replied: ${code.detail}. ") +
                "In Settings › Models › Providers, open this model and set response speed to default or another available tier."
        FailureCode.ModelRateLimited -> "The model service is rate limiting and requests were still too frequent after retrying. Try again later, or check the account's rate limits."
        FailureCode.Network -> "Could not connect to the model service, even after retrying. Check the network and the Base URL."
        FailureCode.ProxyUnreachable ->
            "Could not reach the network proxy, or the proxy did not forward this request, even after retrying. Check that the proxy is running and that the address and port in Settings › App › Network proxy are correct; clear it if you do not need a proxy."
        FailureCode.ProxyAuthFailed -> "The network proxy rejected the username or password (HTTP 407). Check the username and password in the proxy address in Settings › App › Network proxy."
        is FailureCode.Server ->
            if (code.detail != null) "The model service returned an error (HTTP ${code.status}: ${code.detail}). Try again later."
            else "The model service returned an error (HTTP ${code.status}). Try again later."
        FailureCode.StreamCut ->
            "The connection was closed upstream before the model finished replying, even after retrying. This usually means an unstable network, or a relay or gateway with a short idle timeout (common when the model thinks for a long time). Try again later."
        is FailureCode.BadResponse -> {
            val head = if (code.detail.isEmpty()) "The model returned content that could not be parsed" else "The model returned content that could not be parsed: ${code.detail}"
            if (code.inStream) "$head. The error happened mid-stream and persisted after retrying, most likely a temporary relay or provider problem. Try again later, or switch models."
            else "$head. Check that the Base URL and API type match."
        }
        FailureCode.ChatGptLimitReached ->
            "The ChatGPT quota is used up. Try again later. You can check usage in ChatGPT Settings › Usage (chatgpt.com/settings/usage); the Plus 5-hour quota is shared with other apps signed in with ChatGPT. You can also switch models for now."
        is FailureCode.ChatGptNotEligible ->
            "This account cannot use its ChatGPT quota in other apps (it needs Plus or Pro, and the region and account settings must allow it). ${if (code.detail.isEmpty()) "" else "Server note: ${code.detail}. "}You can switch to another model."
        is FailureCode.SignInExpired -> "The ${code.account} sign-in has expired. Sign in again with ${code.account} in Settings › Models."
        is FailureCode.AccountPlanNotAllowed ->
            "Your ${code.account} subscription plan cannot use this API (HTTP 403). ${if (code.detail.isEmpty()) "" else "Server note: ${code.detail}. "}Use a ${code.account} API key instead, or pick another model in Settings › Models."
        is FailureCode.ChainFailed -> {
            val trail = code.trail.joinToString("; ") { "\"${it.name}\"${it.tag}: ${it.summary}" }
            fallback(code.primary) + " This task tried the whole fallback chain and every model failed: $trail."
        }
        is FailureCode.GroupUnavailable ->
            "Model group \"${code.group}\" has no available model${if (code.detail.isEmpty()) "" else " (${code.detail})"}. Check in Settings › Models that group members are enabled and have the needed capabilities, or try again later."
        is FailureCode.GroupExhausted ->
            "Every model in group \"${code.group}\" has hit its limit${if (code.detail.isEmpty()) "" else " (${code.detail})"}. Try again later or adjust the group settings."
        FailureCode.Cancelled -> "Cancelled"
        FailureCode.Aborted -> "The task was interrupted unexpectedly"
    }

    private fun guardWhy(why: GuardWhy): String = when (why) {
        GuardWhy.NoProgressUnresponsive -> "could not read this screen's controls and taps and swipes had no effect; the app may not respond to Ezer's automation"
        GuardWhy.NoProgress -> "the screen stayed the same after several actions"
        GuardWhy.Circling -> "kept returning to the same few screens without making progress"
        GuardWhy.ReadLoop -> "the page did not change and repeated reads did not find the needed content"
        GuardWhy.TooManyFailures -> "actions failed repeatedly"
        GuardWhy.SandboxLoop -> "the same command kept failing when repeated unchanged"
    }
}

private fun chainErrorTag(e: ModelError): String = when (e) {
    is ModelError.Server -> " HTTP ${e.status}"
    is ModelError.RateLimited -> " HTTP 429"
    else -> " ${RetryPolicy.label(e)}"
}

private fun safeServerDetail(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.startsWith("<!", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true) ||
        trimmed.startsWith("<head", ignoreCase = true) ||
        trimmed.startsWith("<body", ignoreCase = true)
    ) return null
    val normalized = trimmed.replace(Regex("""\s+"""), " ")
    val masked = com.shlok.ezer.core.engine.run.record.Redactor.text(normalized).trim()
    return masked.takeIf { it.isNotEmpty() }?.let(::quoted)
}

private fun quoted(detail: String): String =
    when {
        detail.endsWith("..") -> detail
        detail.endsWith(".") -> detail.dropLast(1)
        else -> detail
    }
