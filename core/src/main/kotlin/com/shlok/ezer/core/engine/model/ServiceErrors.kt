package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Turns the words of a service into the errors the app knows. */
internal open class ServiceErrors(protected val model: String) {
    /** The first line that fits wins. */
    open fun of(status: Int, waitMs: Long?, text: ErrorText): ModelError {
        val words = text.words
        val request = status == 400 || status == 403
        return when {
            status == 407 -> ModelError.Proxy(ProxyFailure.AuthFailed)
            text.has("overloaded_error") -> ModelError.Server(529)
            status == 429 && ErrorWords.ZERO_QUOTA in words -> ModelError.ModelNotAvailable(model, text.detail, status)
            (request || status == 404) && ErrorWords.NO_TOOLS in words && "parallel" !in words -> ModelError.ToolsUnsupported(model)
            (request || status == 404) && ErrorWords.MODEL_CLOSED in words -> ModelError.ModelNotAvailable(model, text.detail, status)
            request && ErrorWords.COUNTRY in words -> ModelError.ModelNotAvailable(model, text.detail, status)
            request && ErrorWords.MODEL_UNKNOWN in words -> ModelError.ModelNotFound(model, text.detail)
            status == 400 && ErrorWords.EFFORT in words && ErrorWords.REFUSES in words -> ModelError.ReasoningEffortRejected(text.detail)
            status == 400 && (text.has("content_filter") || text.has("content_policy_violation")) -> ModelError.ContentRefused()
            status == 401 || (status == 400 && ErrorWords.BAD_KEY in words) -> ModelError.Auth()
            status == 402 || ErrorWords.QUOTA in words -> ModelError.QuotaExceeded()
            status == 413 && text.has("rate_limit_exceeded") && !ErrorWords.neverFits(words) -> ModelError.RateLimited(waitMs)
            status == 429 -> ModelError.RateLimited(waitMs)
            status == 413 || (status == 400 && ErrorWords.TOO_LONG in words) -> ModelError.ContextTooLong()
            status == 404 -> ModelError.ModelNotFound(model, text.detail)
            status == 403 -> ModelError.Auth()
            // The service waited too long for the request. Nothing is wrong with it.
            status == 408 -> ModelError.Network()
            status in 500..599 -> ModelError.Server(status)
            status in 400..499 -> ModelError.Server(status, text.detail)
            else -> ModelError.BadResponse("HTTP $status")
        }
    }

    /** An error inside a 200 answer. Null when there is none. */
    fun inside(error: JsonElement?, inStream: Boolean, secrets: List<String>): ModelError? {
        if (error == null || ErrorText.isEmpty(error)) return null
        val text = ErrorText.of(error, error, secrets)
        val status = listOf(text.code, text.type, (error as? JsonObject)?.str("status").orEmpty()).firstNotNullOfOrNull(ErrorWords::statusOf)
        if (status != null) return of(status, WaitTime.of(null, text.words, 0), text)
        val guess = of(400, null, text)
        return if (guess is ModelError.Server && guess.status == 400) ModelError.BadResponse(text.detail, inStream = inStream) else guess
    }
}

/** With a plan of ChatGPT or another account many refusals mean something else than with a key. */
internal class ResponsesErrors(model: String, private val chatGptPlan: Boolean, private val account: String?, private val tierSent: Boolean) : ServiceErrors(model) {
    override fun of(status: Int, waitMs: Long?, text: ErrorText): ModelError = when (text.code) {
        "subscription_sharing_usage_limit_exceeded" -> ModelError.ChatGptLimitReached()
        "subscription_sharing_user_not_eligible" -> ModelError.ChatGptNotEligible(text.detail)
        "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable" -> ModelError.Server(503)
        "subscription_sharing_unsupported_capability", "subscription_sharing_route_not_supported" -> ModelError.BadResponse("The server does not support part of the request")
        "subscription_sharing_invalid_user", "chatpass_v2_scope_not_authorized", "chatpass_v2_invalid_authorization_context" -> ModelError.Auth()
        "context_length_exceeded" -> ModelError.ContextTooLong()
        "insufficient_quota" -> ModelError.QuotaExceeded()
        "model_not_found" -> ModelError.ModelNotFound(model, text.detail)
        "content_filter", "content_policy_violation" -> ModelError.ContentRefused()
        "server_error" -> ModelError.Server(if (status in 500..599) status else 500)
        "rate_limit_exceeded" -> busy(status, waitMs, text)
        else -> when {
            tierSent && status in 400..499 && text.param == "service_tier" -> ModelError.ServiceTierRejected(text.detail)
            status == 429 -> busy(status, waitMs, text)
            status == 403 && ErrorWords.MODEL_UNKNOWN !in text.words -> refusedAccount(text) ?: super.of(status, waitMs, text)
            else -> super.of(status, waitMs, text)
        }
    }

    private fun busy(status: Int, waitMs: Long?, text: ErrorText): ModelError =
        if (chatGptPlan) ModelError.ChatGptLimitReached() else super.of(if (status == 413) status else 429, waitMs, text)

    private fun refusedAccount(text: ErrorText): ModelError? = when {
        chatGptPlan -> ModelError.ChatGptNotEligible(text.detail)
        account != null -> ModelError.AccountPlanNotAllowed(account, text.detail)
        else -> null
    }
}
