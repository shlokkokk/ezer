package com.shlok.ezer.core.model

import com.shlok.ezer.core.screen.observation.ReadTag
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
sealed interface Part {
    @Serializable
    data class Text(val text: String) : Part
    
    @Serializable data class Image(
        val pngBase64: String,
        val mime: String = "image/png",
        val width: Int = 0,
        val height: Int = 0,
        val screenshotId: Int? = null,
    ) : Part
    /**
     * [opaque]: adapter-private data that the SAME adapter must send back unchanged when this call is
     * replayed; other adapters ignore it.
     */
    @Serializable data class ToolCall(val id: String, val name: String, val argsJson: String, val opaque: String? = null) : Part
    
    @Serializable data class ToolResult(val callId: String, val content: String, val isError: Boolean, val reads: List<ReadTag> = emptyList()) : Part
    
    @Serializable data class Thinking(val text: String, val opaque: String? = null) : Part
}

@Serializable
enum class Role { System, User, Assistant, Tool }

@Serializable
enum class Author { User, Ezer }

@Serializable
data class Message(
    val role: Role,
    val parts: List<Part>,
    val author: Author,
    @Transient val uncached: Boolean = false,
)

data class ToolSpec(val name: String, val description: String, val parametersJsonSchema: String)

enum class StopReason { EndTurn, ToolUse, MaxTokens, Other }

data class Usage(
    val inputTokens: Int, val outputTokens: Int, val cachedInputTokens: Int = 0, val reasoningTokens: Int = 0,
    /** A provider can explicitly report zero cache reads. An absent counter has no cache-rate denominator. */
    val cacheReported: Boolean = cachedInputTokens > 0,
)

data class ModelReply(val parts: List<Part>, val stopReason: StopReason, val usage: Usage?)
