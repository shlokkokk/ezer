package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.TokenEstimate as ModelTokenEstimate

/**
 * Token estimation helper for the agent loop.
 * Delegates character and image math to [ModelTokenEstimate].
 */
object TokenEstimate {
    const val PIXELS_PER_TOKEN: Double = ModelTokenEstimate.PIXELS_PER_TOKEN
    const val IMAGE_TOKENS: Int = 1000
    const val MIN_SCALE: Double = ModelTokenEstimate.MIN_SCALE
    const val MAX_SCALE: Double = ModelTokenEstimate.MAX_SCALE
    const val WIDE_RATE: Double = 0.75
    const val OTHER_RATE: Double = 0.25

    fun image(width: Int, height: Int): Int = ModelTokenEstimate.image(width, height)

    fun of(text: String): Int = ModelTokenEstimate.of(text)

    fun of(messages: List<Message>): Int = ModelTokenEstimate.of(messages)

    fun calibrated(previous: Double?, estimated: Int, actual: Int): Double =
        ModelTokenEstimate.calibrated(previous, estimated, actual)

    fun clip(text: String, maxTokens: Int, hint: String = "..."): String =
        ModelTokenEstimate.clip(text, maxTokens, hint)
}
