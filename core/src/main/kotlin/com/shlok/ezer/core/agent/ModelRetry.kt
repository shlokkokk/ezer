package com.shlok.ezer.core.agent

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.RateLimitGovernor
import kotlinx.coroutines.delay

internal class ModelRetry(
    private val policy: RetryPolicy,
    private val maxRetries: Int = policy.maxRetries,
    private val hasNext: Boolean = false,
) {
    
    var retries = 0
        private set

    
    fun waitAfter(e: ModelError, model: String, waited: Long): Long? {
        val wait = if (e is ModelError.RateLimited) {
            val wait = RateLimitGovernor.reportRateLimited(model, e.retryAfterMs)
            val withinRetryLimit = retries < maxRetries && (!hasNext || retries < RATE_LIMIT_FAILOVER_RETRIES)
            val withinWaitLimit = !hasNext || wait <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS
            if (!withinRetryLimit || !withinWaitLimit || waited + wait > policy.taskWaitBudgetMs) return null
            wait
        } else {
            policy.delayFor(e, retries, waited, maxRetries) ?: return null
        }
        retries += 1
        return wait
    }

    
    suspend fun pause(e: ModelError, wait: Long) {
        if (e !is ModelError.RateLimited) delay(wait)
    }

    companion object {
        
        private const val RATE_LIMIT_FAILOVER_RETRIES = 1
        
        private const val RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS = 5_000L

        
        fun skipCooling(model: String, later: List<String>): Boolean =
            RateLimitGovernor.remainingMs(model) > RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS &&
                later.any { RateLimitGovernor.remainingMs(it) <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS }

        
        suspend fun beforeSend(model: String) = RateLimitGovernor.awaitClear(model)

        
        fun succeeded(model: String) = RateLimitGovernor.reportSuccess(model)
    }
}
