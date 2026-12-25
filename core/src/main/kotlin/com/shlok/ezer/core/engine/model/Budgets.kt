package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.run.record.RunMetrics

/** Which limits a user can set at all. */
object TokenBudgetLimits {
    const val MIN = 10_000L
    const val MAX = 100_000_000L
    fun valid(value: Long): Boolean = value in MIN..MAX
}

/** How much the app may do by itself in one day. */
object ProactiveBudget {
    const val DEFAULT_DAILY_LIMIT = 200_000L
    const val CALL_LIMIT_FLOOR = 200L
    const val TOKENS_PER_CALL_ALLOWANCE = 250L
    const val TRIAGE_SHARE_PERCENT = 80L

    enum class Limit { Tokens, Calls }

    /** Services that report no tokens are held by the number of calls. */
    fun callLimit(tokenLimit: Long): Long = maxOf(CALL_LIMIT_FLOOR, tokenLimit / TOKENS_PER_CALL_ALLOWANCE)

    /** The first cheap look leaves something for the work itself. */
    fun triageShare(limit: Long): Long = limit / 100 * TRIAGE_SHARE_PERCENT + limit % 100 * TRIAGE_SHARE_PERCENT / 100

    fun exhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = reached(tokensToday, callsToday, tokenLimit, callLimit(tokenLimit))
    fun triageExhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = reached(tokensToday, callsToday, triageShare(tokenLimit), triageShare(callLimit(tokenLimit)))
    fun limitOf(stored: Long?): Long = stored?.takeIf(TokenBudgetLimits::valid) ?: DEFAULT_DAILY_LIMIT
    fun allowed(usedToday: Long, limit: Long): Boolean = usedToday < limit

    fun check(usedToday: Long, limit: Long, callsToday: Long = 0) = when (exhausted(usedToday, callsToday, limit)) {
        null -> Unit
        Limit.Tokens -> throw ModelError.ProactiveBudgetExceeded(limit, usedToday)
        Limit.Calls -> throw ModelError.ProactiveBudgetExceeded(callLimit(limit), callsToday, byCalls = true)
    }

    private fun reached(tokens: Long, calls: Long, tokenLimit: Long, callLimit: Long): Limit? =
        if (!allowed(tokens, tokenLimit)) Limit.Tokens else if (!allowed(calls, callLimit)) Limit.Calls else null
}

/** How many tokens one task may use. */
object TaskLimit {
    val CHOICES = listOf(100_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L)
    private const val LOOK_BACK = 30
    private const val ENOUGH = 3

    /** A saved value that makes no sense means no limit, never a task that ends at once. */
    fun saved(value: Long): Long? = value.takeIf(TokenBudgetLimits::valid)

    data class Usual(val tasks: Int, val middle: Long, val most: Long)

    /** What tasks took lately. */
    fun usual(runs: List<RunMetrics>): Usual? {
        val used = runs.sortedByDescending { it.startedAtMs }.take(LOOK_BACK).map(::tokens).filter { it > 0 }.sorted()
        return if (used.size < ENOUGH) null else Usual(used.size, used[used.size / 2], used.last())
    }

    private fun tokens(run: RunMetrics): Long =
        if (run.allInputTokens == null && run.allOutputTokens == null) run.tokens else (run.allInputTokens ?: 0) + (run.allOutputTokens ?: 0)
}
