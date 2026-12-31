package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.engine.model.ModelErrors
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure
import kotlin.random.Random

/** How often and how long to wait for a model that failed for a moment. */
class RetryPolicy(
    val maxRetries: Int = 3,
    private val baseMs: Long = 1_000,
    private val maxBackoffMs: Long = 8_000,
    private val retryAfterCapMs: Long = 30_000,
    /** All waits of one task together. */
    val taskWaitBudgetMs: Long = 5 * 60_000,
    private val jitter: () -> Double = { Random.nextDouble() },
) {
    init {
        require(maxRetries >= 0 && taskWaitBudgetMs >= 0) { "retries and waiting time cannot be negative" }
        require(baseMs > 0 && maxBackoffMs >= baseMs && retryAfterCapMs >= SHORTEST_ASKED_MS) { "waiting times do not fit together" }
    }

    /** Null: do not try again. */
    fun delayFor(e: Throwable, retriesSoFar: Int, waitedInTaskMs: Long = 0, maxRetries: Int = this.maxRetries): Long? {
        if (!transient(e) || retriesSoFar >= maxRetries) return null
        val asked = (e as? ModelError.RateLimited)?.retryAfterMs
        val wait = asked?.coerceIn(SHORTEST_ASKED_MS, retryAfterCapMs) ?: backoff(retriesSoFar)
        return if (waitedInTaskMs + wait > taskWaitBudgetMs) null else wait
    }

    /** Doubles each time. Half of it is left to chance, so that many phones do not come back at the same moment. */
    private fun backoff(retries: Int): Long {
        val half = (baseMs shl retries.coerceAtMost(20)).coerceAtMost(maxBackoffMs) / 2
        return half + (half * jitter().coerceIn(0.0, 1.0)).toLong()
    }

    companion object {
        private const val SHORTEST_ASKED_MS = 1_000L
        val NONE = RetryPolicy(maxRetries = 0)

        fun transient(e: Throwable): Boolean = ModelErrors.transient(e)

        /** A short name for records. */
        fun label(e: Throwable): String = when (e) {
            is ModelError.Server -> "server_${e.status}"
            is ModelError.Network -> "network"
            is ModelError.StreamCut -> "stream_cut"
            is ModelError.RateLimited -> "rate_limited"
            is ModelError.Proxy -> if (e.failure == ProxyFailure.Unreachable) "proxy_unreachable" else "proxy_auth"
            is ModelError.BadResponse -> if (e.inStream) "stream_bad_response" else "BadResponse"
            else -> e::class.simpleName.orEmpty()
        }
    }
}
