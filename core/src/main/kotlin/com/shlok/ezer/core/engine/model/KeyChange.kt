package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.KeyRejection
import com.shlok.ezer.core.model.ModelError

/** Whether another key could help. An error may be wrapped several times. */
fun keyRejectionOf(error: Throwable): KeyRejection? =
    generateSequence(error) { it.cause }.take(MAX_CAUSES).firstNotNullOfOrNull { e ->
        when (e) {
            is ModelError.Auth -> KeyRejection(401, null)
            is ModelError.QuotaExceeded -> KeyRejection(429, null)
            is ModelError.RateLimited -> KeyRejection(429, e.retryAfterMs)
            is ModelError.Server -> if (e.status == 429) KeyRejection(429, null) else null
            // After a 403 the key is fine, only this model is not for it. A 429 rests it.
            is ModelError.ModelNotAvailable -> if (e.status == 403 || e.status == 429) KeyRejection(e.status, null, record = e.status == 429) else null
            else -> null
        }
    }

/**
 * Sends with one key after the other until one is not refused. Each key is used once at most.
 * Without a [ledger] or a key there is one attempt.
 */
suspend fun <T> withKeyRotation(
    nextKey: () -> String?, ledger: KeyLedger?, rejectionOf: (T) -> KeyRejection?, succeeded: (T) -> Boolean, send: suspend (String?) -> T,
): T {
    val keys = UntriedKeys(nextKey)
    var key = keys.next()
    while (true) {
        val result = send(key)
        val rejection = rejectionOf(result)
        if (ledger == null || key == null) return result
        if (rejection == null) {
            if (succeeded(result)) ledger.accepted(key)
            return result
        }
        if (rejection.record) ledger.rejected(key, rejection.retryAfterMs, rejection.status)
        key = keys.next() ?: return result
    }
}

/** The same for a [send] that throws. When [mayRetry] says no, something of the answer has already reached the user. */
suspend fun <T> withKeyRotationOnFailure(
    nextKey: () -> String?, ledger: KeyLedger?, mayRetry: () -> Boolean = { true }, send: suspend (String?) -> T,
): T = changingKeys(nextKey, ledger, mayRetry) { key -> send(key).also { if (key != null) ledger?.accepted(key) } }

/** Like [withKeyRotationOnFailure], but [send] itself reports a success, because it knows earlier. */
internal suspend fun <T> changingKeys(nextKey: () -> String?, ledger: KeyLedger?, mayRetry: () -> Boolean, send: suspend (String?) -> T): T {
    val keys = UntriedKeys(nextKey)
    var key = keys.next()
    while (true) {
        try {
            return send(key)
        } catch (e: Exception) {
            val rejection = keyRejectionOf(e)
            if (rejection == null || ledger == null || key == null) throw e
            if (rejection.record) ledger.rejected(key, rejection.retryAfterMs, rejection.status)
            key = (if (mayRetry()) keys.next() else null) ?: throw e
        }
    }
}

private class UntriedKeys(private val nextKey: () -> String?) {
    private val used = HashSet<String>()

    /** Other requests take keys too, so the same one may come twice in a row although another is free. */
    fun next(): String? {
        repeat(used.size + MORE_LOOKS) {
            val key = nextKey()?.takeIf { it.isNotEmpty() } ?: return null
            if (used.add(key)) return key
        }
        return null
    }

    private companion object {
        const val MORE_LOOKS = 3
    }
}

private const val MAX_CAUSES = 8
