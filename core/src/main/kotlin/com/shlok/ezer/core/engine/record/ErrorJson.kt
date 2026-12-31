package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

/** Stands for an error whose class this reader cannot build. */
class RecordedError(val kind: String, message: String?) : Exception(message)

/** Errors decide about retries and backups, so a model error comes back as the same class with the same values. */
internal object ErrorJson {
    fun write(e: Throwable): JsonObject = buildJsonObject {
        put("kind", e::class.simpleName.orEmpty())
        when (e) {
            is ModelError -> fields(e)
            is AppAccessDenied -> { put("code", e.code); e.packageName?.let { put("packageName", it) } }
            is RecordedError -> { put("kind", e.kind); e.message?.let { put("message", it) } }
            is IOException -> { put("io", true); e.message?.let { put("message", it) } }
            else -> e.message?.let { put("message", it) }
        }
    }

    private fun JsonObjectBuilder.fields(e: ModelError) {
        put("model", true)
        when (e) {
            is ModelError.IllegalHeader -> put("header", e.header)
            is ModelError.ProactiveBudgetExceeded -> { put("limit", e.limit); put("used", e.used); put("byCalls", e.byCalls) }
            is ModelError.TaskLimitReached -> { put("limit", e.limit); put("used", e.used) }
            is ModelError.RateLimited -> e.retryAfterMs?.let { put("retryAfterMs", it) }
            is ModelError.ModelNotFound -> { put("name", e.model); put("detail", e.detail) }
            is ModelError.ModelNotAvailable -> { put("name", e.model); put("detail", e.detail); put("status", e.status) }
            is ModelError.ToolsUnsupported -> put("name", e.model)
            is ModelError.Proxy -> put("failure", e.failure.name)
            is ModelError.Server -> { put("status", e.status); e.detail?.let { put("detail", it) } }
            is ModelError.ReasoningEffortRejected -> put("detail", e.detail)
            is ModelError.ServiceTierRejected -> put("detail", e.detail)
            is ModelError.ChatGptNotEligible -> put("detail", e.detail)
            is ModelError.SignInExpired -> put("account", e.account)
            is ModelError.AccountPlanNotAllowed -> { put("account", e.account); put("detail", e.detail) }
            is ModelError.BadResponse -> { put("detail", e.detail); put("inStream", e.inStream) }
            is ModelError.ChainFailed -> {
                put("primary", write(e.primary))
                put("entries", JsonArray(e.entries.map { (name, error) -> buildJsonObject { put("name", name); put("error", write(error)) } }))
            }
            is ModelError.GroupUnavailable -> { put("group", e.group); put("detail", e.detail) }
            is ModelError.GroupExhausted -> { put("group", e.group); put("detail", e.detail) }
            is ModelError.Auth, is ModelError.QuotaExceeded, is ModelError.ContextTooLong, is ModelError.Network, is ModelError.StreamCut,
            is ModelError.ContentRefused, is ModelError.ChatGptLimitReached -> Unit
        }
    }

    fun read(o: JsonObject): Throwable {
        val kind = o.str("kind").orEmpty()
        if (o.bool("model") == true) return model(kind, o)
        if (kind == "AppAccessDenied") return AppAccessDenied(o.str("code").orEmpty(), o.str("packageName"))
        return if (o.bool("io") == true) IOException(o.str("message")) else RecordedError(kind, o.str("message"))
    }

    private fun model(kind: String, o: JsonObject): ModelError {
        fun s(k: String) = o.str(k).orEmpty()
        fun n(k: String) = o.long(k) ?: 0
        fun nested(j: JsonObject?) = read(requireNotNull(j) { "The recorded error $kind is not complete" }) as ModelError
        return when (kind) {
            "Auth" -> ModelError.Auth()
            "IllegalHeader" -> ModelError.IllegalHeader(s("header"))
            "QuotaExceeded" -> ModelError.QuotaExceeded()
            "ProactiveBudgetExceeded" -> ModelError.ProactiveBudgetExceeded(n("limit"), n("used"), o.bool("byCalls") == true)
            "TaskLimitReached" -> ModelError.TaskLimitReached(n("limit"), n("used"))
            "RateLimited" -> ModelError.RateLimited(o.long("retryAfterMs"))
            "ContextTooLong" -> ModelError.ContextTooLong()
            "ModelNotFound" -> ModelError.ModelNotFound(s("name"), s("detail"))
            "ModelNotAvailable" -> ModelError.ModelNotAvailable(s("name"), s("detail"), o.int("status") ?: 0)
            "ToolsUnsupported" -> ModelError.ToolsUnsupported(s("name"))
            "Network" -> ModelError.Network()
            "Proxy" -> ModelError.Proxy(enumValueOf<ProxyFailure>(s("failure")))
            "StreamCut" -> ModelError.StreamCut()
            "Server" -> ModelError.Server(o.int("status") ?: 0, o.str("detail"))
            "ContentRefused" -> ModelError.ContentRefused()
            "ReasoningEffortRejected" -> ModelError.ReasoningEffortRejected(s("detail"))
            "ServiceTierRejected" -> ModelError.ServiceTierRejected(s("detail"))
            "ChatGptLimitReached" -> ModelError.ChatGptLimitReached()
            "ChatGptNotEligible" -> ModelError.ChatGptNotEligible(s("detail"))
            "SignInExpired" -> ModelError.SignInExpired(s("account"))
            "AccountPlanNotAllowed" -> ModelError.AccountPlanNotAllowed(s("account"), s("detail"))
            "BadResponse" -> ModelError.BadResponse(s("detail"), inStream = o.bool("inStream") == true)
            "ChainFailed" -> ModelError.ChainFailed(nested(o.obj("primary")), o.list("entries").map { it.str("name").orEmpty() to nested(it.obj("error")) })
            "GroupUnavailable" -> ModelError.GroupUnavailable(s("group"), s("detail"))
            "GroupExhausted" -> ModelError.GroupExhausted(s("group"), s("detail"))
            else -> throw IllegalArgumentException("The recording holds a model error this reader does not know: $kind")
        }
    }
}
