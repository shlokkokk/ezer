package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.engine.model.OutputLimit
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.Usage
import kotlin.math.ceil

/**
 * How full a model's window may get. [usable]: without the room for the answer. Above [trigger] the history is made shorter, down to [target].
 * [minTrigger]: a user cannot set the trigger lower.
 */
class ContextLimits private constructor(val window: Int, val usable: Int, val trigger: Int, val margin: Int, val target: Int, val minTrigger: Int) {
    companion object {
        const val MARGIN_TOKENS = 13_000
        const val AFTER_COMPACTION = 0.5
        const val MIN_TRIGGER_SHARE = 0.5

        fun of(window: Int, triggerOverride: Int? = null, maxOutput: Int? = null): ContextLimits {
            if (window <= 0) return ContextLimits(0, 0, 0, 0, 0, 0)
            val usable = window - OutputLimit.of(window, maxOutput)
            val margin = (usable / 4).coerceAtMost(MARGIN_TOKENS)
            val lowest = (window * MIN_TRIGGER_SHARE).toInt().coerceAtMost(usable)
            val trigger = (triggerOverride ?: (usable - margin)).coerceIn(lowest, usable)
            val target = (usable * AFTER_COMPACTION).toInt().coerceAtMost(trigger - margin).coerceAtLeast(0)
            return ContextLimits(window, usable, trigger, margin, target, lowest)
        }
    }
}

/** How many tokens the next request has. What a model counted for its last answer is certain, only what came after it is estimated. */
internal object UsageMeter {
    /** [overhead]: the estimate for system prompt and tools at that time. */
    data class Anchor(val usage: Usage, val overhead: Int)

    fun of(messages: List<Message>, overhead: Int, scale: Double, anchorOf: (Message) -> Anchor? = { null }): Int {
        for (i in messages.indices.reversed()) {
            val counted = messages[i].takeIf { it.role == Role.Assistant }?.let(anchorOf) ?: continue
            val since = TokenEstimate.of(messages.subList(i + 1, messages.size)) + overhead - counted.overhead
            return counted.usage.inputTokens + resent(counted.usage) + estimate(since, scale)
        }
        return estimate(TokenEstimate.of(messages) + overhead, scale)
    }

    /** What of an answer goes along the next time: not the thinking. */
    fun resent(u: Usage): Int = maxOf(u.outputTokens - u.reasoningTokens, 0)
    fun estimate(tokens: Int, scale: Double): Int = ceil(tokens * scale).toInt()
}

/** [aggressive]: a model said the request was too long, so from then on more is folded. */
internal data class CompactionState(val aggressive: Boolean = false, val lastFolded: Int = 0, val lastAggressive: Boolean = false)

internal object CompactionPolicy {
    /** Second: whether this is worth a line in the record. */
    fun sent(s: CompactionState, folded: Int): Pair<CompactionState, Boolean> {
        val now = s.copy(lastFolded = folded, lastAggressive = s.aggressive)
        return now to (folded > 0 && now != s)
    }

    /** Second: whether it is worth to ask again. Only once, and only when the request gets shorter. */
    fun overflow(s: CompactionState, retried: Boolean, shrinks: () -> Boolean): Pair<CompactionState, Boolean> = s.copy(aggressive = true) to (!retried && shrinks())
}
