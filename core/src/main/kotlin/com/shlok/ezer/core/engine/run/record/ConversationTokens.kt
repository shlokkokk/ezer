package com.shlok.ezer.core.engine.run.record

data class ConversationTokens(
    val tokens: Long,
    val turns: Int,
    val missing: Int,
) {
    val partial: Boolean get() = missing > 0

    companion object {
        fun of(turns: List<Pair<String?, Long?>>): ConversationTokens {
            val seen = HashSet<String>()
            var total = 0L
            var count = 0
            var missing = 0
            for ((runId, value) in turns) {
                if (runId != null && !seen.add(runId)) continue
                count++
                if (value == null) missing++ else total += value
            }
            return ConversationTokens(total, count, missing)
        }
    }
}
