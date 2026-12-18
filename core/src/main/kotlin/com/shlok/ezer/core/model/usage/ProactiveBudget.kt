package com.shlok.ezer.core.model.usage

import com.shlok.ezer.core.model.ModelError

object ProactiveBudget {
    const val DEFAULT_DAILY_LIMIT = 200_000L

    
    const val CALL_LIMIT_FLOOR = 200L

    
    const val TOKENS_PER_CALL_ALLOWANCE = 250L

    
    const val TRIAGE_SHARE_PERCENT = 80L

    
    enum class Limit { Tokens, Calls }

    
    fun callLimit(tokenLimit: Long): Long = maxOf(CALL_LIMIT_FLOOR, tokenLimit / TOKENS_PER_CALL_ALLOWANCE)

    
    fun triageShare(limit: Long): Long = limit * TRIAGE_SHARE_PERCENT / 100

    
    fun exhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = when {
        !allowed(tokensToday, tokenLimit) -> Limit.Tokens
        !allowed(callsToday, callLimit(tokenLimit)) -> Limit.Calls
        else -> null
    }

    
    fun triageExhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = when {
        !allowed(tokensToday, triageShare(tokenLimit)) -> Limit.Tokens
        !allowed(callsToday, triageShare(callLimit(tokenLimit))) -> Limit.Calls
        else -> null
    }

    
    fun limitOf(stored: Long?): Long = stored?.takeIf(TokenBudgetLimits::valid) ?: DEFAULT_DAILY_LIMIT

    
    fun allowed(usedToday: Long, limit: Long): Boolean = usedToday < limit

    
    fun check(usedToday: Long, limit: Long, callsToday: Long = 0) {
        if (!allowed(usedToday, limit)) throw ModelError.ProactiveBudgetExceeded(limit, usedToday)
        val calls = callLimit(limit)
        if (!allowed(callsToday, calls)) throw ModelError.ProactiveBudgetExceeded(calls, callsToday, byCalls = true)
    }
}
