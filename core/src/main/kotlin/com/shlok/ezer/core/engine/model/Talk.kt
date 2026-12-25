package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What every adapter gets asked, with the few rules that hold for all services. */
internal class Talk(val system: String, val messages: List<Message>, val tools: List<ToolSpec>, private val seesImages: Boolean, val oneCall: Boolean) {
    /** The messages from here on change with every request, so nothing after this place is worth a cache mark. */
    val tail: Int = messages.indexOfFirst { it.uncached }.let { if (it < 0) messages.size else it }

    /** Texts and pictures in their order. Empty texts are left out, services refuse them. */
    fun content(message: Message): List<Part> = message.parts.mapNotNull { part ->
        when (part) {
            is Part.Image -> if (seesImages) part else Part.Text(NO_IMAGE)
            is Part.Text -> part.takeIf { it.text.isNotEmpty() }
            else -> null
        }
    }

    /** All instructions as one text, for services that take them only at the top. */
    fun systemText(): String = (listOf(system) + messages.filter { it.role == Role.System }.map { it.plainText() }).filter { it.isNotBlank() }.joinToString("\n\n")

    companion object {
        const val NO_IMAGE = "[screenshot omitted: the current model cannot see images]"
    }
}

internal fun Message.plainText(): String = parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
internal fun Message.results(): List<Part.ToolResult> = parts.filterIsInstance<Part.ToolResult>()
internal fun Message.calls(): List<Part.ToolCall> = parts.filterIsInstance<Part.ToolCall>()
internal fun Message.thinking(): List<Part.Thinking> = parts.filterIsInstance<Part.Thinking>()

internal fun ToolSpec.schema(): JsonElement = try {
    Json.parseToJsonElement(parametersJsonSchema)
} catch (e: SerializationException) {
    throw IllegalArgumentException("Parameter schema for tool $name is not valid JSON", e)
}

/** A model may have written broken arguments. No service takes them back. */
internal fun Part.ToolCall.arguments(): JsonObject = soundObject(argsJson) ?: JsonObject(emptyMap())
internal fun Part.ToolCall.argumentsText(): String = if (soundObject(argsJson) != null) argsJson else "{}"

internal fun soundObject(text: String): JsonObject? = Json.jsonObjectOrNull(text)?.takeIf { it.isSound() }

/** The parser takes any bare word as a value. */
internal fun JsonElement.isSound(): Boolean = when (this) {
    is JsonObject -> values.all { it.isSound() }
    is JsonArray -> all { it.isSound() }
    is JsonNull -> true
    is JsonPrimitive -> isString || content == "true" || content == "false" || NUMBER.matches(content)
}

private val NUMBER = Regex("""-?\d+(\.\d+)?([eE][+-]?\d+)?""")

/** How much a reply may hold. */
internal object ReplyRoom {
    private const val DEFAULT = 32_000
    private const val CAP = 64_000

    fun known(caps: Capabilities): Int? = caps.maxOutputTokens?.takeIf { it > 0 }?.let { fit(minOf(it, CAP), caps.contextTokens) }
    fun of(caps: Capabilities): Int = known(caps) ?: fit(DEFAULT, caps.contextTokens)

    private fun fit(tokens: Int, window: Int): Int = if (window <= 0) tokens else minOf(tokens, window / 4)
}

/** Results are matched by the id of their call, so an id may stand only once in a conversation. */
internal class CallIds(messages: List<Message>, private val outside: Outside) {
    private val taken = messages.flatMapTo(HashSet()) { m -> m.calls().map { it.id } }

    fun own(id: String): String = if (taken.add(id)) id else new(id.take(MAX_KEPT))

    fun new(start: String): String {
        while (true) "$start-${outside.randomText()}".let { if (taken.add(it)) return it }
    }

    private companion object {
        const val MAX_KEPT = 40
    }
}
