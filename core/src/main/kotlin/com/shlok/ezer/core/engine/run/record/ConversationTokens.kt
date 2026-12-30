package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.run.record.RunMetrics

/** What a conversation used so far. [missing] of its [turns] are not known or not fully known. */
data class ConversationTokens(val tokens: Long, val turns: Int, val missing: Int) {
    val partial: Boolean get() = missing > 0

    companion object {
        /** One turn, or null when nothing is known. [includeSideCalls]: with everything asked beside the main talk. */
        fun turn(m: RunMetrics?, includeSideCalls: Boolean = false): Long? {
            if (m == null) return null
            val input = m.allInputTokens
            val output = m.allOutputTokens
            val all = if (input != null && output != null) input + output else null
            return (if (includeSideCalls) all ?: m.tokens else m.tokens).takeIf { it > 0 }
        }

        fun of(runIds: List<String>, metrics: Map<String, RunMetrics>): ConversationTokens? {
            val turns = runIds.distinct().map(metrics::get)
            val tokens = turns.sumOf { it?.tokens ?: 0L }
            return if (tokens > 0) ConversationTokens(tokens, turns.size, turns.count { it == null || it.callsWithoutUsage > 0 }) else null
        }
    }
}
