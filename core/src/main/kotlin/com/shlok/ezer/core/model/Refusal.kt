package com.shlok.ezer.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

object Refusal {
    val GEMINI_FINISHES = setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "IMAGE_SAFETY")
    const val CHAT_FINISH = "content_filter"
    const val ANTHROPIC_STOP = "refusal"
    
    val ERROR_CODES = setOf("content_filter", "content_policy_violation")

    
    fun geminiBlocked(root: JsonObject): Boolean =
        ((root["promptFeedback"] as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.contentOrNull != null

    
    fun check(refused: Boolean) {
        if (refused) throw ModelError.ContentRefused()
    }
}
