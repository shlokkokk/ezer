package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelErrors

data class RetryPolicy(
    val maxRetries: Int = DEFAULT_MAX_RETRIES,
    val baseMs: Long = DEFAULT_BASE_MS,
    val maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
    val retryAfterCapMs: Long = DEFAULT_RETRY_AFTER_CAP_MS,
    val taskWaitBudgetMs: Long = DEFAULT_TASK_WAIT_BUDGET_MS,
) {
    companion object {
        const val DEFAULT_MAX_RETRIES = 3
        const val DEFAULT_BASE_MS = 1_000L
        const val DEFAULT_MAX_BACKOFF_MS = 8_000L
        const val DEFAULT_RETRY_AFTER_CAP_MS = 30_000L
        const val DEFAULT_TASK_WAIT_BUDGET_MS = 5 * 60_000L
        const val MIN_RETRY_AFTER_MS = 1_000L

        val NONE = RetryPolicy(maxRetries = 0)
    }
}

object ModelRetry {
    fun isTransient(error: Throwable): Boolean = ModelErrors.transient(error)

    fun delayMs(
        error: Throwable,
        retriesSoFar: Int,
        policy: RetryPolicy,
        jitter: Double = 0.5,
    ): Long? {
        if (!isTransient(error)) return null
        if (retriesSoFar >= policy.maxRetries) return null
        val j = jitter.coerceIn(0.0, 1.0)
        return if (error is ModelError.RateLimited && error.retryAfterMs != null) {
            error.retryAfterMs!!.coerceIn(RetryPolicy.MIN_RETRY_AFTER_MS, policy.retryAfterCapMs)
        } else {
            val shift = minOf(retriesSoFar.coerceAtLeast(0), 20)
            val ceiling = minOf(policy.maxBackoffMs, policy.baseMs shl shift)
            ceiling / 2 + (ceiling / 2 * j).toLong()
        }
    }
}
