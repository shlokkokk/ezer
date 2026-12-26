package com.shlok.ezer.core.engine.agent

data class CompactionState(
    val aggressive: Boolean = false,
    val lastFolded: Int = 0,
    val lastAggressive: Boolean = false,
) {
    fun sent(folded: Int, isAggressive: Boolean = aggressive): Pair<CompactionState, Boolean> {
        val report = folded > 0 && (folded != lastFolded || isAggressive != lastAggressive)
        return copy(lastFolded = folded, lastAggressive = isAggressive) to report
    }

    fun overflow(shrinks: () -> Boolean): Pair<CompactionState, Boolean> {
        if (aggressive) return this to false
        val next = copy(aggressive = true)
        return next to shrinks()
    }
}
