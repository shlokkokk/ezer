package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.model.OutputLimit

class ContextLimits private constructor(
    val window: Int, val usable: Int, val trigger: Int, val margin: Int, val target: Int,
    val minTrigger: Int,
) {
    companion object {
        
        const val MARGIN_TOKENS = 13_000
        
        const val AFTER_COMPACTION = 0.5
        
        const val MIN_TRIGGER_SHARE = 0.5

        
        fun of(window: Int, triggerOverride: Int? = null, maxOutput: Int? = null): ContextLimits {
            val w = window.coerceAtLeast(0)
            val usable = if (w == 0) 0 else w - OutputLimit.of(w, maxOutput)
            val margin = minOf(MARGIN_TOKENS, usable / 4)
            val floor = minOf((w * MIN_TRIGGER_SHARE).toInt(), usable)
            val trigger = (triggerOverride ?: (usable - margin)).coerceIn(floor, usable)
            val target = minOf((usable * AFTER_COMPACTION).toInt(), trigger - margin).coerceAtLeast(0)
            return ContextLimits(w, usable, trigger, margin, target, floor)
        }
    }
}
