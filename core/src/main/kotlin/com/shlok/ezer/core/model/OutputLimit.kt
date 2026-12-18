package com.shlok.ezer.core.model

object OutputLimit {
    
    const val DEFAULT = 32_000

    
    const val CAP = 64_000

    
    fun known(caps: Capabilities): Int? = known(caps.contextTokens, caps.maxOutputTokens)

    
    fun of(caps: Capabilities): Int = of(caps.contextTokens, caps.maxOutputTokens)

    fun known(window: Int, maxOutput: Int?): Int? = maxOutput?.takeIf { it > 0 }?.let { clamp(it, window) }

    fun of(window: Int, maxOutput: Int?): Int = known(window, maxOutput) ?: clamp(DEFAULT, window)

    private fun clamp(tokens: Int, window: Int): Int {
        val capped = minOf(tokens, CAP)
        return if (window > 0) minOf(capped, window / 4) else capped
    }
}
