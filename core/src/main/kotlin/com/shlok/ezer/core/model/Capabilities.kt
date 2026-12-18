package com.shlok.ezer.core.model

data class Capabilities(
    val toolCalls: Boolean,
    val vision: Boolean,
    val contextTokens: Int,
    val reasoning: Boolean,
    
    val groundingVerified: Boolean = false,
    
    val promptCaching: PromptCaching = PromptCaching.Implicit,
    
    val maxImages: Int = Int.MAX_VALUE,
    
    val compactionTriggerTokens: Int? = null,
    
    val compactionEveryRounds: Int? = null,
    
    val maxOutputTokens: Int? = null,
)

enum class PromptCaching(val wire: String) {
    Implicit("implicit"), Explicit("explicit"), None("none");

    companion object {
        fun of(wire: String?): PromptCaching = entries.firstOrNull { it.wire == wire } ?: Implicit
    }
}

enum class ModelRole { Main, Vision, Light }
