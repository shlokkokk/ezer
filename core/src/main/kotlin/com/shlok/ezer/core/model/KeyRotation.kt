package com.shlok.ezer.core.model

import kotlinx.coroutines.CancellationException

data class KeyRejection(val status: Int, val retryAfterMs: Long?, val record: Boolean = true)

fun interface KeyLedger {
    fun rejected(key: String, retryAfterMs: Long?, status: Int)
    fun accepted(key: String) {}
}

suspend fun <T> withKeyRotation(
    nextKey: () -> String?,
    ledger: KeyLedger?,
    rejectionOf: (T) -> KeyRejection?,
    succeeded: (T) -> Boolean,
    send: suspend (String?) -> T,
): T {
    var key = nextKey()
    val attempted = mutableSetOf(key)
    while (true) {
        val result = send(key)
        val rejection = rejectionOf(result)
        if (rejection == null) {
            if (key != null && succeeded(result)) ledger?.accepted(key)
            return result
        }
        if (key == null || ledger == null) return result
        if (rejection.record) ledger.rejected(key, rejection.retryAfterMs, rejection.status)
        val next = nextKey()
        if (next.isNullOrBlank() || !attempted.add(next)) return result
        key = next
    }
}

internal suspend fun requestWithKeyRotation(
    nextKey: () -> String?,
    ledger: KeyLedger?,
    mapError: (status: Int, retryAfter: String?, body: String) -> ModelError,
    send: suspend (String?) -> RawResponse,
): RawResponse = withKeyRotation(nextKey, ledger, { response ->
    if (response.status in 200..299) null
    else keyRejectionOf(mapError(response.status, response.retryAfter, response.body))
        ?.let { if (it.status == 429) it else it.copy(status = response.status) }
}, { it.status in 200..299 }, send)

fun keyRejectionOf(error: Throwable): KeyRejection? = generateSequence(error) { it.cause }
    .take(MAX_CAUSE_DEPTH)
    .firstNotNullOfOrNull { cause ->
        when (cause) {
            is ModelError.Auth -> KeyRejection(401, null)
            is ModelError.RateLimited -> KeyRejection(429, cause.retryAfterMs)
            is ModelError.QuotaExceeded -> KeyRejection(429, null)
            is ModelError.ModelNotAvailable -> when (cause.status) {
                429 -> KeyRejection(429, null)
                403 -> KeyRejection(403, null, record = false)
                else -> null
            }
            is ModelError.Server -> cause.status.takeIf { it in REJECTED_KEY_STATUSES }?.let { KeyRejection(it, null) }
            else -> null
        }
    }

private val REJECTED_KEY_STATUSES = setOf(401, 403, 429)
private const val MAX_CAUSE_DEPTH = 8

suspend fun <T> withKeyRotationOnFailure(
    nextKey: () -> String?,
    ledger: KeyLedger?,
    mayRetry: () -> Boolean = { true },
    send: suspend (String?) -> T,
): T {
    var key = nextKey()
    val attempted = mutableSetOf(key)
    while (true) {
        val failure = try {
            val result = send(key)
            key?.let { ledger?.accepted(it) }
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            e
        }
        val rejection = keyRejectionOf(failure)
        if (rejection == null || key == null || ledger == null || !mayRetry()) throw failure
        if (rejection.record) ledger.rejected(key, rejection.retryAfterMs, rejection.status)
        val next = nextKey()
        if (next.isNullOrBlank() || !attempted.add(next)) throw failure
        key = next
    }
}
