package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure
import com.shlok.ezer.core.engine.safety.guard.GuardCode

sealed interface FailureCode {
    data class StepLimit(val maxSteps: Int) : FailureCode
    data object CloseoutNoResult : FailureCode
    data class NoNewData(val limit: Int) : FailureCode
    data object NoAnswer : FailureCode
    data object ToolCallAsText : FailureCode
    data class ModelException(val detail: String) : FailureCode
    data class GuardStop(val code: GuardCode, val why: GuardWhy) : FailureCode
    data object ModelAuth : FailureCode
    data object IllegalHeader : FailureCode
    data object QuotaExceeded : FailureCode
    data object ProactiveBudget : FailureCode
    data class TaskLimit(val limit: Long) : FailureCode
    data class ModelNotFound(val model: String = "", val detail: String = "") : FailureCode
    data class ModelNotAvailable(val model: String = "") : FailureCode
    data class ToolsUnsupported(val model: String = "") : FailureCode
    data object ContextTooLong : FailureCode
    data object ContentRefused : FailureCode
    data class ReasoningEffortRejected(val detail: String = "") : FailureCode
    data class ServiceTierRejected(val detail: String = "") : FailureCode
    data object ModelRateLimited : FailureCode
    data object Network : FailureCode
    data object ProxyUnreachable : FailureCode
    data object ProxyAuthFailed : FailureCode
    data class Server(val status: Int, val detail: String? = null) : FailureCode
    data object StreamCut : FailureCode
    data class BadResponse(val detail: String = "", val inStream: Boolean = false) : FailureCode
    data object ChatGptLimitReached : FailureCode
    data class ChatGptNotEligible(val detail: String = "") : FailureCode
    data class SignInExpired(val account: String = "ChatGPT") : FailureCode
    data class AccountPlanNotAllowed(val account: String, val detail: String = "") : FailureCode
    data class ChainFailed(val primary: FailureCode, val trail: String) : FailureCode
    data class GroupUnavailable(val group: String = "", val detail: String = "") : FailureCode
    data class GroupExhausted(val group: String = "", val detail: String = "") : FailureCode
    data object Cancelled : FailureCode
    data object Aborted : FailureCode
}

enum class GuardWhy {
    NoProgressUnresponsive,
    NoProgress,
    Circling,
    ReadLoop,
    TooManyFailures,
    SandboxLoop,
}

object FailureTexts {
    fun fromModelError(e: ModelError): FailureCode = when (e) {
        is ModelError.Auth -> FailureCode.ModelAuth
        is ModelError.IllegalHeader -> FailureCode.IllegalHeader
        is ModelError.QuotaExceeded -> FailureCode.QuotaExceeded
        is ModelError.ProactiveBudgetExceeded -> FailureCode.ProactiveBudget
        is ModelError.TaskLimitReached -> FailureCode.TaskLimit(e.limit)
        is ModelError.ModelNotFound -> FailureCode.ModelNotFound(e.model, e.detail)
        is ModelError.ModelNotAvailable -> FailureCode.ModelNotAvailable(e.model)
        is ModelError.ToolsUnsupported -> FailureCode.ToolsUnsupported(e.model)
        is ModelError.ContextTooLong -> FailureCode.ContextTooLong
        is ModelError.ContentRefused -> FailureCode.ContentRefused
        is ModelError.ReasoningEffortRejected -> FailureCode.ReasoningEffortRejected(e.detail)
        is ModelError.ServiceTierRejected -> FailureCode.ServiceTierRejected(e.detail)
        is ModelError.RateLimited -> FailureCode.ModelRateLimited
        is ModelError.Network -> FailureCode.Network
        is ModelError.Proxy -> when (e.failure) {
            ProxyFailure.Unreachable -> FailureCode.ProxyUnreachable
            ProxyFailure.AuthFailed -> FailureCode.ProxyAuthFailed
        }
        is ModelError.Server -> FailureCode.Server(e.status, sanitizeDetail(e.detail))
        is ModelError.StreamCut -> FailureCode.StreamCut
        is ModelError.BadResponse -> FailureCode.BadResponse(e.detail, e.inStream)
        is ModelError.ChatGptLimitReached -> FailureCode.ChatGptLimitReached
        is ModelError.ChatGptNotEligible -> FailureCode.ChatGptNotEligible(e.detail)
        is ModelError.SignInExpired -> FailureCode.SignInExpired(e.account)
        is ModelError.AccountPlanNotAllowed -> FailureCode.AccountPlanNotAllowed(e.account, e.detail)
        is ModelError.ChainFailed -> {
            val trail = e.entries.joinToString("; ") { (name, err) -> "$name: ${err.message ?: err::class.simpleName}" }
            FailureCode.ChainFailed(fromModelError(e.primary), trail)
        }
        is ModelError.GroupUnavailable -> FailureCode.GroupUnavailable(e.group, e.detail)
        is ModelError.GroupExhausted -> FailureCode.GroupExhausted(e.group, e.detail)
    }

    private fun sanitizeDetail(detail: String?): String? {
        if (detail.isNullOrBlank()) return null
        val trimmed = detail.trim()
        val lower = trimmed.lowercase()
        if (lower.startsWith("<!doctype") || lower.startsWith("<html") || "<body" in lower) return null
        return trimmed.take(200)
    }

    fun guardWhy(why: GuardWhy): String = when (why) {
        GuardWhy.NoProgressUnresponsive -> "the screen stopped responding to actions"
        GuardWhy.NoProgress -> "actions stopped producing visible progress"
        GuardWhy.Circling -> "repeatedly visiting the same states in a cycle"
        GuardWhy.ReadLoop -> "reading the same content repeatedly without acting"
        GuardWhy.TooManyFailures -> "too many failed actions in a row"
        GuardWhy.SandboxLoop -> "repeating the same failing sandbox command"
    }

    fun fallback(code: FailureCode): String = when (code) {
        is FailureCode.StepLimit ->
            "Reached the step limit of ${code.maxSteps} steps; the task was not finished."
        FailureCode.CloseoutNoResult ->
            "The task steps were completed, but the model did not return a result."
        is FailureCode.NoNewData ->
            "No new data was read ${code.limit} times in a row, so the task stopped."
        FailureCode.NoAnswer ->
            "The model stopped acting without giving an answer."
        FailureCode.ToolCallAsText ->
            "The server did not recognize the model's tool call and returned it as plain text, so it could not run."
        is FailureCode.ModelException ->
            "Model call error: ${code.detail}"
        is FailureCode.GuardStop ->
            "Safely stopped (${code.code.wire}): ${guardWhy(code.why)}."
        FailureCode.ModelAuth ->
            "The model service rejected the request: the API key is invalid or lacks permission. Check in Settings that the API key is correct and allowed to use this model."
        FailureCode.IllegalHeader ->
            "The API key contains unusable characters. In Settings > Models, paste only the key itself, without notes, line breaks or emoji."
        FailureCode.QuotaExceeded ->
            "The model account quota is used up. Check the balance or plan with your provider."
        FailureCode.ProactiveBudget ->
            "Proactive features reached today's budget limit. They resume automatically when the local date changes."
        is FailureCode.TaskLimit ->
            "Stopped: this task used the ${code.limit} tokens allowed for one task."
        is FailureCode.ModelNotFound -> {
            val check = "Check the model name and Base URL in Settings > Models."
            when {
                code.model.isNotEmpty() && code.detail.isNotEmpty() ->
                    "Calling model \"${code.model}\": the server replied: ${code.detail}. The model name may be wrong, or the service may be temporarily unavailable. $check"
                code.model.isEmpty() ->
                    "Model not found. $check"
                else ->
                    "Model \"${code.model}\" does not exist at this provider. $check"
            }
        }
        is FailureCode.ModelNotAvailable ->
            "Model \"${code.model.ifEmpty { "current model" }}\" is not enabled for this account or you lack permission. Pick another model in Settings > Models, or enable it in the provider console."
        is FailureCode.ToolsUnsupported ->
            "Model \"${code.model.ifEmpty { "current model" }}\" does not support tool calls, and Ezer needs tools to work. Pick a model with tool calling in Settings > Models."
        FailureCode.ContextTooLong ->
            "The conversation exceeds the model's context length. Use a model with a longer context, or split the task into smaller parts."
        FailureCode.ContentRefused ->
            "The model refused to process this content. Rephrase the task or try another model."
        is FailureCode.ReasoningEffortRejected ->
            "The model does not accept the selected reasoning effort. The server replied: ${code.detail}. In Settings > Models, set reasoning effort to default or a level the server supports."
        is FailureCode.ServiceTierRejected -> {
            val replied = if (code.detail.isNotBlank()) "The server replied: ${code.detail}. " else ""
            "OpenAI does not accept the selected response speed. ${replied}In Settings > Models > Providers, open this model and set response speed to default or another available tier."
        }
        FailureCode.ModelRateLimited ->
            "The model service is rate limiting and requests were still too frequent after retrying. Try again later, or check the account's rate limits."
        FailureCode.Network ->
            "Could not connect to the model service, even after retrying. Check the network and the Base URL."
        FailureCode.ProxyUnreachable ->
            "Could not reach the network proxy, or the proxy did not forward this request, even after retrying. Check that the proxy is running and that the address and port in Settings > App > Network proxy are correct; clear it if you do not need a proxy."
        FailureCode.ProxyAuthFailed ->
            "The network proxy rejected the username or password (HTTP 407). Check the username and password in the proxy address in Settings > App > Network proxy."
        is FailureCode.Server -> {
            val detail = sanitizeDetail(code.detail)
            val suffix = if (detail != null) ": $detail" else ""
            "The model service returned an error (HTTP ${code.status}$suffix). Try again later."
        }
        FailureCode.StreamCut ->
            "The connection was closed upstream before the model finished replying, even after retrying. This usually means an unstable network, or a relay or gateway with a short idle timeout (common when the model thinks for a long time). Try again later."
        is FailureCode.BadResponse -> {
            val detail = if (code.detail.isNotBlank()) ": ${code.detail}" else ""
            val advice = if (code.inStream) {
                " The stream ended with malformed data. Try again later."
            } else {
                " Check the Base URL and provider compatibility in Settings > Models."
            }
            "The model returned content that could not be parsed$detail.$advice"
        }
        FailureCode.ChatGptLimitReached ->
            "The ChatGPT quota is used up. Try again later."
        is FailureCode.ChatGptNotEligible -> {
            val suffix = if (code.detail.isNotBlank()) ": ${code.detail}" else ""
            "This account cannot use its ChatGPT quota in other apps$suffix."
        }
        is FailureCode.SignInExpired ->
            "The ${code.account} sign-in has expired. Sign in again with ${code.account} in Settings > Models."
        is FailureCode.AccountPlanNotAllowed -> {
            val suffix = if (code.detail.isNotBlank()) ": ${code.detail}" else ""
            "Your ${code.account} subscription plan cannot use this API (HTTP 403)$suffix."
        }
        is FailureCode.ChainFailed ->
            "${fallback(code.primary)} This task tried the whole fallback chain and every model failed: ${code.trail}."
        is FailureCode.GroupUnavailable -> {
            val suffix = if (code.detail.isNotBlank()) " (${code.detail})" else ""
            "Model group \"${code.group}\" has no available model$suffix."
        }
        is FailureCode.GroupExhausted -> {
            val suffix = if (code.detail.isNotBlank()) " (${code.detail})" else ""
            "Every model in group \"${code.group}\" has hit its limit$suffix."
        }
        FailureCode.Cancelled -> "Cancelled"
        FailureCode.Aborted -> "The task was interrupted unexpectedly"
    }
}
