package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.tool.ArgError
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Shared validation, workspace path safety, and thread-safe per-task allowance
 * helpers for all media engine capabilities (video, image, audio, transcribe, devicefiles).
 */
internal object MediaShared {

    const val WORKSPACE_PREFIX = "/workspace/"
    const val MAX_NAME_LEN = 120

    /**
     * Validates that [raw] is a strict path inside `/workspace/` with no empty, `.`, or `..` segments.
     * Throws [ArgError] with `[field]: reason` before any paid call or allowance reservation.
     */
    fun requireWorkspacePath(raw: String, field: String): String {
        val p = raw.trim()
        if (p.isEmpty()) throw ArgError(field, "must not be blank")
        if (!p.startsWith(WORKSPACE_PREFIX)) {
            throw ArgError(field, "must be under /workspace/")
        }
        if (p.contains('\u0000') || p.contains('\\')) {
            throw ArgError(field, "contains invalid path characters")
        }
        val tail = p.removePrefix(WORKSPACE_PREFIX)
        if (tail.isEmpty()) throw ArgError(field, "must point to a file under /workspace/")
        val segments = tail.split('/')
        for (seg in segments) {
            if (seg.isEmpty() || seg == "." || seg == "..") {
                throw ArgError(field, "must not contain empty, '.' or '..' segments")
            }
        }
        return p
    }

    /**
     * Normalizes an optional output file name BEFORE any paid call (fixes F3).
     * Explicit blank text is treated as absent (`null`). Names longer than [maxLen] fail immediately.
     */
    fun optionalName(rawArgs: JsonObject, field: String = "name", maxLen: Int = MAX_NAME_LEN): String? {
        val el = rawArgs[field] ?: return null
        if (el is JsonNull) return null
        val prim = el as? JsonPrimitive ?: throw ArgError(field, "must be a string")
        if (!prim.isString) throw ArgError(field, "must be a string")
        val trimmed = prim.content.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length > maxLen) throw ArgError(field, "must be at most $maxLen characters")
        return trimmed
    }

    /** Reads an optional string list without treating null as an error. */
    fun optionalStringList(rawArgs: JsonObject, field: String, maxItems: Int, itemMax: Int = 500): List<String>? {
        val el = rawArgs[field] ?: return null
        if (el is JsonNull) return null
        val arr = el as? JsonArray ?: throw ArgError(field, "must be an array of strings")
        if (arr.size > maxItems) throw ArgError(field, "must have at most $maxItems items")
        return arr.map { item ->
            val prim = item as? JsonPrimitive
            if (prim == null || !prim.isString || prim.content.isBlank() || prim.content.length > itemMax) {
                throw ArgError(field, "items must be non-blank strings up to $itemMax characters")
            }
            prim.content.trim()
        }
    }

    /**
     * Returns true ONLY for errors that prove no paid generation was performed (fixes F6).
     * Network errors, timeouts, 5xx, unconfirmed submits, and unreadable responses return false.
     */
    fun isSurelyNotBilled(e: Throwable): Boolean = when (e) {
        is ModelError.Auth,
        is ModelError.QuotaExceeded,
        is ModelError.ChatGptLimitReached,
        is ModelError.RateLimited,
        is ModelError.ContentRefused,
        is ModelError.ModelNotFound,
        is ModelError.ModelNotAvailable,
        is ModelError.IllegalHeader,
        is ModelError.ToolsUnsupported,
        is ModelError.ServiceTierRejected,
        is ModelError.ReasoningEffortRejected,
        is ModelError.AccountPlanNotAllowed,
        is ModelError.ChatGptNotEligible,
        is ModelError.SignInExpired,
        is ModelError.ProactiveBudgetExceeded,
        is ModelError.TaskLimitReached,
        -> true
        is ModelError.Server -> e.status in 400..499
        is ModelError.ChainFailed -> isSurelyNotBilled(e.primary)
        else -> false
    }

    /** Thread-safe per-task allowance counter for paid calls (images, videos). */
    class TaskAllowance(val limit: Int) {
        private val lock = Any()
        private var usedCount = 0

        val used: Int get() = synchronized(lock) { usedCount }

        /** Atomically reserves [amount] units if within [limit]; returns new used count or null if refused. */
        fun reserve(amount: Int): Int? = synchronized(lock) {
            if (amount <= 0) return usedCount
            if (usedCount + amount > limit) return null
            usedCount += amount
            usedCount
        }

        /** Refunds [amount] units (never below zero). Call ONLY when surely not billed. */
        fun refund(amount: Int): Unit = synchronized(lock) {
            if (amount > 0) usedCount = (usedCount - amount).coerceAtLeast(0)
        }
    }

    /** Maps a [ModelError] into `(code, recoverable)` using the given prefix (`image`, `video`, `audio`, `transcribe`). */
    fun mapModelError(prefix: String, e: ModelError): Pair<String, Boolean> = when (e) {
        is ModelError.Auth, is ModelError.SignInExpired -> "${prefix}_auth_failed" to false
        is ModelError.QuotaExceeded, is ModelError.ChatGptLimitReached -> "${prefix}_quota_exceeded" to false
        is ModelError.RateLimited -> "${prefix}_rate_limited" to true
        is ModelError.ContentRefused -> "${prefix}_content_filtered" to true
        is ModelError.ModelNotFound -> "${prefix}_model_missing" to false
        is ModelError.ModelNotAvailable, is ModelError.AccountPlanNotAllowed, is ModelError.ChatGptNotEligible ->
            "${prefix}_model_unavailable" to false
        is ModelError.Network, is ModelError.StreamCut, is ModelError.Proxy -> "${prefix}_network_failed" to true
        is ModelError.Server -> "${prefix}_server_error" to true
        is ModelError.BadResponse -> "${prefix}_bad_response" to true
        is ModelError.ChainFailed -> mapModelError(prefix, e.primary)
        else -> "${prefix}_failed" to true
    }
}
