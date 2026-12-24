package com.shlok.ezer.core.model

import com.shlok.ezer.core.net.ProxyFailure

sealed class ModelError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Auth : ModelError("The API key is invalid or lacks permission")
    
    class IllegalHeader(val header: String) : ModelError("The request header contains unusable characters")
    class QuotaExceeded : ModelError("Quota used up")
    
    class ProactiveBudgetExceeded(val limit: Long, val used: Long, val byCalls: Boolean = false) : ModelError("Today's proactive budget is used up")
    /** The task used as many tokens as its owner allows for one task. */
    class TaskLimitReached(val limit: Long, val used: Long) : ModelError("The token limit for one task is reached")
    class RateLimited(val retryAfterMs: Long?) : ModelError("Too many requests, try again later")
    class ContextTooLong : ModelError("The conversation exceeds the model's context length")
    
    class ModelNotFound(val model: String = "", val detail: String = "") :
        ModelError(if (model.isEmpty()) "Model not found" else "Model \"$model\" not found")
    
    class ModelNotAvailable(val model: String = "", val detail: String = "", val status: Int = 0) :
        ModelError(if (model.isEmpty()) "This account cannot use the model (not enabled or no permission)" else "This account cannot use model \"$model\" (not enabled or no permission)")
    
    class ToolsUnsupported(val model: String = "") :
        ModelError(if (model.isEmpty()) "The model does not support tool calls" else "Model \"$model\" does not support tool calls")
    class Network(cause: Throwable? = null) : ModelError("Network connection failed", cause)
    
    class Proxy(val failure: ProxyFailure, cause: Throwable? = null) : ModelError(
        when (failure) {
            ProxyFailure.Unreachable -> "Cannot reach the network proxy"
            ProxyFailure.AuthFailed -> "The network proxy rejected the username or password"
        },
        cause,
    )
    
    class StreamCut : ModelError("The connection closed before the reply finished")
    
    class Server(val status: Int, val detail: String? = null) : ModelError(
        "Model service error (HTTP $status)" + (detail?.takeIf { it.isNotBlank() }?.let { ": " + it.take(200) } ?: ""),
    )
    class ContentRefused : ModelError("The model refused to process this content")
    
    class ReasoningEffortRejected(val detail: String) : ModelError("The model does not accept the selected reasoning effort")
    class ServiceTierRejected(val detail: String) : ModelError("OpenAI does not accept the selected response speed")
    
    class ChatGptLimitReached : ModelError("ChatGPT quota used up")
    
    class ChatGptNotEligible(val detail: String = "") :
        ModelError(if (detail.isEmpty()) "This account cannot use its ChatGPT quota in other apps" else "This account cannot use its ChatGPT quota in other apps: $detail")
    
    class SignInExpired(val account: String = "ChatGPT") : ModelError("Sign-in expired, please sign in again")
    
    class AccountPlanNotAllowed(val account: String, val detail: String = "") :
        ModelError("Your $account subscription plan cannot use this API")
    
    class BadResponse(val detail: String = "", cause: Throwable? = null, val inStream: Boolean = false) :
        ModelError(if (detail.isEmpty()) "The model returned content that could not be parsed" else "The model returned content that could not be parsed: $detail", cause) {
        
        fun inStream(): BadResponse = if (inStream) this else BadResponse(detail, cause, inStream = true)
    }
    
    class ChainFailed(val primary: ModelError, val entries: List<Pair<String, ModelError>>) :
        ModelError(primary.message.orEmpty())

    
    class GroupUnavailable(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "Model group \"$group\" has no available model" else "Model group \"$group\" has no available model: $detail")

    
    class GroupExhausted(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "Every model in group \"$group\" has hit its limit" else "Every model in group \"$group\" has hit its limit: $detail")
}

object ModelErrors {
    fun transient(e: Throwable): Boolean = when (e) {
        is ModelError.RateLimited, is ModelError.Network -> true
        is ModelError.StreamCut, is ModelError.BadResponse -> streamFault(e)
        is ModelError.Server -> e.status in 500..599
        is ModelError.Proxy -> e.failure == ProxyFailure.Unreachable
        else -> false
    }

    
    fun streamFault(e: Throwable): Boolean = e is ModelError.StreamCut || (e is ModelError.BadResponse && e.inStream)
}
