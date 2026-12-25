package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Capabilities

/** How many tokens a reply may have. It never takes more than a quarter of the window. */
object OutputLimit {
    const val DEFAULT = 32_000
    const val CAP = 64_000

    /** Null when nobody knows the limit of the model. */
    fun known(caps: Capabilities): Int? = known(caps.contextTokens, caps.maxOutputTokens)
    fun of(caps: Capabilities): Int = of(caps.contextTokens, caps.maxOutputTokens)
    fun known(window: Int, maxOutput: Int?): Int? = maxOutput?.takeIf { it > 0 }?.let { fit(minOf(it, CAP), window) }
    fun of(window: Int, maxOutput: Int?): Int = known(window, maxOutput) ?: fit(DEFAULT, window)

    private fun fit(tokens: Int, window: Int): Int = if (window <= 0) tokens else minOf(tokens, window / 4)
}
