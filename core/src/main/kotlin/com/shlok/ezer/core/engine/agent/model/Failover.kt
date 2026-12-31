package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.engine.model.ModelErrors
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure

/** Whether another model of a group could do better, and how long the failed one rests. */
object FailoverPolicy {
    private const val MINUTE = 60_000L

    /** The account or the model itself is the trouble: nothing changes by asking again. */
    private fun own(e: Throwable) = e is ModelError.Auth || e is ModelError.QuotaExceeded || e is ModelError.SignInExpired || e is ModelError.AccountPlanNotAllowed ||
        e is ModelError.ChatGptLimitReached || e is ModelError.ChatGptNotEligible

    fun canFailover(e: Throwable): Boolean = own(e) || when (e) {
        is ModelError.ModelNotFound, is ModelError.ModelNotAvailable, is ModelError.ToolsUnsupported -> true
        is ModelError.Network, is ModelError.RateLimited -> true
        is ModelError.Server -> e.status == 429 || e.status >= 500
        is ModelError.Proxy -> e.failure == ProxyFailure.Unreachable
        else -> ModelErrors.streamFault(e)
    }

    fun cooldownMs(e: Throwable, failures: Int): Long = when {
        e is ModelError.RateLimited -> (e.retryAfterMs ?: (MINUTE / 2)).coerceIn(5_000, 30 * MINUTE)
        own(e) -> 5 * MINUTE
        else -> ((MINUTE / 2) shl (failures - 1).coerceIn(0, 5)).coerceAtMost(10 * MINUTE)
    }
}

/** Which of the user's backup models comes next. Each has its own account and address, so more errors lead on than within a group. */
internal object Failover {
    fun nextIndex(e: ModelError, fromIndex: Int, chainSize: Int): Int? {
        val leadsOn = FailoverPolicy.canFailover(e) ||
            e is ModelError.IllegalHeader || e is ModelError.Server || e is ModelError.Proxy || e is ModelError.GroupUnavailable || e is ModelError.GroupExhausted
        return (fromIndex + 1).takeIf { leadsOn && it < chainSize }
    }
}
