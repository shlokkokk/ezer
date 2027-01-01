package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.engine.net.RateLimits
import com.shlok.ezer.core.model.ModelError
import kotlinx.coroutines.delay

/** Counts the tries of one request to one model. [hasNext]: another model could take over, so a busy one is not waited for long. */
internal class ModelRetry(private val policy: RetryPolicy, private val maxRetries: Int = policy.maxRetries, private val hasNext: Boolean = false) {
    var retries = 0
        private set

    /** Null: give up on this model. [waited]: what the task has waited already. */
    fun waitAfter(e: ModelError, model: String, waited: Long): Long? {
        val wait = if (e !is ModelError.RateLimited) policy.delayFor(e, retries, waited, maxRetries) else {
            // Reported in any case: every other request to this model has to know.
            val left = limits.reportRateLimited(model, e.retryAfterMs)
            val tries = if (hasNext) minOf(maxRetries, TRIES_WITH_NEXT) else maxRetries
            left.takeIf { retries < tries && waited + it <= policy.taskWaitBudgetMs && (!hasNext || it <= PATIENCE_WITH_NEXT_MS) }
        }
        if (wait != null) retries++
        return wait
    }

    /** A busy model is waited for in [beforeSend], together with everyone else. */
    suspend fun pause(e: ModelError, wait: Long) {
        if (e !is ModelError.RateLimited) delay(wait)
    }

    companion object {
        private const val TRIES_WITH_NEXT = 1
        private const val PATIENCE_WITH_NEXT_MS = 5_000L

        /** Shared by all requests of the app: a limit belongs to the account, not to a task. */
        @Volatile internal var limits = RateLimits()

        /** True when [model] rests for long and one of the [later] ones does not. */
        fun skipCooling(model: String, later: List<String>): Boolean =
            limits.remainingMs(model) > PATIENCE_WITH_NEXT_MS && later.any { limits.remainingMs(it) <= PATIENCE_WITH_NEXT_MS }

        fun restsFor(model: String): Long = limits.remainingMs(model)
        suspend fun beforeSend(model: String) = limits.awaitClear(model)
        fun succeeded(model: String) = limits.reportSuccess(model)
    }
}
