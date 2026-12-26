package com.shlok.ezer.core.engine.agent

import kotlin.math.min

/**
 * Tracks per-provider rate-limit backoff and Retry-After windows.
 */
class RateLimitGovernor(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(
        val nextAllowedMs: Long,
        val consecutive: Int,
    )

    private val entries = HashMap<String, Entry>()

    @Synchronized
    fun recordRateLimit(providerKey: String, retryAfterMs: Long?): Long {
        val now = clock()
        val prev = entries[providerKey]
        val consecutive = (prev?.consecutive ?: 0) + 1
        val waitMs = if (retryAfterMs != null && retryAfterMs > 0L) {
            retryAfterMs.coerceIn(MIN_RETRY_AFTER_MS, RETRY_AFTER_CAP_MS)
        } else {
            val shift = min(consecutive - 1, 10)
            min(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl shift)
        }
        val until = maxOf(prev?.nextAllowedMs ?: 0L, now + waitMs)
        entries[providerKey] = Entry(until, consecutive)
        return (until - now).coerceAtLeast(0L)
    }

    @Synchronized
    fun recordSuccess(providerKey: String) {
        entries.remove(providerKey)
    }

    @Synchronized
    fun waitRemainingMs(providerKey: String): Long {
        val e = entries[providerKey] ?: return 0L
        return (e.nextAllowedMs - clock()).coerceAtLeast(0L)
    }

    companion object {
        const val MIN_RETRY_AFTER_MS = 1_000L
        const val RETRY_AFTER_CAP_MS = 30_000L
        const val BASE_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 60_000L
    }
}
