package com.shlok.ezer.core.model.usage

object TokenBudgetLimits {
    const val MIN = 10_000L
    const val MAX = 100_000_000L

    fun valid(value: Long): Boolean = value in MIN..MAX
}
