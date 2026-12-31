package com.shlok.ezer.core.model

import com.shlok.ezer.core.net.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

object ModelHttp {
    class Reply(val status: Int, val retryAfter: String?, val body: String) {
        val ok: Boolean get() = status in 200..299
    }

    
    suspend fun send(http: OkHttpClient, request: Request): Reply =
        HttpSupport.execute(http, request).let { Reply(it.status, it.retryAfter, it.body) }

    
    fun openAiError(status: Int, retryAfter: String?, body: String, model: String): ModelError =
        ModelAccessErrors.of(status, body, model) ?: reasoningEffortRejected(status, body) ?: when {
            status == 400 && errorCode(body) in Refusal.ERROR_CODES -> ModelError.ContentRefused()
            status == 401 -> ModelError.Auth()
            status == 402 || body.contains("insufficient_quota") -> ModelError.QuotaExceeded()
            status == 429 -> ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, body))
            contextTooLong(status, body) -> ModelError.ContextTooLong()
            status == 404 -> ModelError.ModelNotFound(model, ModelAccessErrors.jsonDetail(body))
            status == 403 -> forbidden(body, model)
            else -> fallback(status, body)
        }

    /** A key is not wrong because the service does not answer in this country. */
    internal fun forbidden(body: String, model: String): ModelError =
        if (COUNTRY.containsMatchIn(body)) ModelError.ModelNotAvailable(model, ModelAccessErrors.detail(body), 403) else ModelError.Auth()

    
    fun fallback(status: Int, body: String): ModelError = when {
        status in 500..599 -> ModelError.Server(status)
        status >= 400 -> ModelError.Server(status, ModelAccessErrors.detail(body))
        else -> ModelError.BadResponse("HTTP $status ${body.take(200)}")
    }

    
    private fun errorCode(body: String): String? {
        val error = json.jsonObjectOrNull(body)?.get("error") as? JsonObject ?: return null
        return ((error["code"] ?: error["type"]) as? JsonPrimitive)?.contentOrNull
    }

    /** The error in a piece of a stream, or null when there is none. Gateways that fill every field send `"error":null`. */
    fun streamError(root: JsonObject, model: String = ""): ModelError? {
        val error = root["error"]
        if (error == null || error is JsonNull) return null
        val words = errorWords(root)
        if (words.any { it in Refusal.ERROR_CODES }) return ModelError.ContentRefused()
        val status = statusSaid(root)
        if (status !in BUSY && saysContextTooLong(error.toString())) return ModelError.ContextTooLong()
        val text = error.toString().take(200)
        // Without any code nothing says that the request was wrong, so it may be tried again like a broken stream.
        if (status == null) return ModelError.BadResponse(text, inStream = words.isEmpty())
        val known = openAiError(status, null, root.toString(), model)
        return when {
            known !is ModelError.Server -> known
            known.status >= 500 -> ModelError.Server(known.status, ((error as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull)
            else -> ModelError.BadResponse(text)
        }
    }

    /** The HTTP status an error stands for when it arrives in a stream or with status 200, from its `code` or `type`. */
    internal fun statusSaid(root: JsonObject): Int? {
        if (root["error"].let { it == null || it is JsonNull }) return null
        val words = errorWords(root)
        return words.firstNotNullOfOrNull(STATUS_OF::get)
            ?: words.firstNotNullOfOrNull { word -> word.toIntOrNull()?.takeIf { it in 400..599 } }
            ?: words.firstNotNullOfOrNull(VAGUE_STATUS_OF::get)
    }

    private fun errorWords(root: JsonObject): List<String> {
        val error = root["error"] as? JsonObject
        fun word(from: JsonObject?, key: String) = (from?.get(key) as? JsonPrimitive)?.contentOrNull
        return listOfNotNull(word(error, "code"), word(error, "type") ?: word(root, "type")).filter { it.isNotBlank() && it != "error" }
    }

    private val BUSY = setOf(429, 503, 529)

    private val STATUS_OF = mapOf(
        "rate_limit_error" to 429, "rate_limit_exceeded" to 429,
        "overloaded_error" to 529, "server_is_overloaded" to 503, "slow_down" to 503,
        "insufficient_quota" to 402, "billing_error" to 402,
        "authentication_error" to 401, "invalid_api_key" to 401, "permission_error" to 403,
        "model_not_found" to 404, "not_found_error" to 404, "context_length_exceeded" to 400,
        "content_filter" to 400, "content_policy_violation" to 400,
    )

    /** Words that services also send together with a more exact number. */
    private val VAGUE_STATUS_OF = mapOf("server_error" to 500, "api_error" to 500, "invalid_request_error" to 400)

    private val COUNTRY = Regex("""unsupported_country|(?:country|region|territory)[^.\n]{0,40}not supported""", RegexOption.IGNORE_CASE)

    
    fun contextTooLong(status: Int, body: String): Boolean = status == 400 && saysContextTooLong(body)

    
    fun reasoningEffortRejected(status: Int, body: String): ModelError.ReasoningEffortRejected? {
        if (status != 400) return null
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val error = root?.get("error") as? JsonObject
        val param = (error?.get("param") as? JsonPrimitive)?.contentOrNull ?: (root?.get("param") as? JsonPrimitive)?.contentOrNull
        val lower = body.lowercase()
        val namesParameter = param in setOf("reasoning.effort", "reasoning_effort") ||
            (param == null && ("reasoning.effort" in lower || "reasoning_effort" in lower))
        val rejected = listOf("invalid", "unsupported", "not supported", "unknown").any { it in lower }
        return if (namesParameter && rejected) ModelError.ReasoningEffortRejected(ModelAccessErrors.detail(body)) else null
    }

    
    internal fun saysContextTooLong(text: String): Boolean = CONTEXT_TOO_LONG.containsMatchIn(text)

    private val CONTEXT_TOO_LONG = Regex(
        """(?:exceed|longer than|larger than|greater than|max)[^.\n]{0,40}?(?:context[ _](?:length|size|limit|window)|model[ _]length)|context_length|maximum context|context length of only""",
        RegexOption.IGNORE_CASE,
    )

    private val json = Json { ignoreUnknownKeys = true }

    
    fun isGeminiInvalidKey(status: Int, body: String): Boolean {
        if (status != 400) return false
        val error = json.jsonObjectOrNull(body)?.get("error") as? JsonObject
        val reasons = (error?.get("details") as? JsonArray)?.mapNotNull { detail ->
            ((detail as? JsonObject)?.get("reason") as? JsonPrimitive)?.contentOrNull
        }.orEmpty()
        if (reasons.any { it == "API_KEY_INVALID" }) return true
        val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull ?: body
        return "API_KEY_INVALID" in message || "API key not valid" in message
    }

    
    fun geminiError(status: Int, retryAfter: String?, body: String, model: String): ModelError {
        val err = json.jsonObjectOrNull(body)?.get("error") as? JsonObject
        val st = (err?.get("status") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val msg = (err?.get("message") as? JsonPrimitive)?.contentOrNull ?: body
        val lower = msg.lowercase()
        ModelAccessErrors.of(status, body, model)?.let { return it }
        return when {
            status == 401 || status == 403 -> ModelError.Auth()
            isGeminiInvalidKey(status, body) -> ModelError.Auth()
            status == 429 || st == "RESOURCE_EXHAUSTED" -> ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, msg))
            status == 404 -> ModelError.ModelNotFound(model, ModelAccessErrors.jsonDetail(body))
            status == 413 || (status == 400 && lower.contains("token") &&
                (lower.contains("exceed") || lower.contains("too long") || lower.contains("maximum"))) -> ModelError.ContextTooLong()
            else -> fallback(status, body)
        }
    }
}
