package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** JSON that a model wrote into its text. */
object ModelJson {
    const val JSON_ONLY = "The previous reply could not be parsed as JSON. Output exactly one JSON object, with no code fences and no other text, in the format given by the system prompt."

    /** Models forget quotes. */
    private val FORGIVING = Json { isLenient = true }

    private const val MAX_TRIES = 1_000

    /** The first `{...}` that can be read. What stands around it does not matter. */
    fun firstObject(text: String): JsonObject? {
        var at = text.indexOf('{')
        // After one that cannot be read, one inside it may still be fine. The limit keeps a text full of braces from taking seconds.
        repeat(MAX_TRIES) {
            if (at < 0) return null
            endOf(text, at)?.let { end -> FORGIVING.jsonObjectOrNull(text.substring(at, end + 1)) }?.let { return it }
            at = text.indexOf('{', at + 1)
        }
        return null
    }

    /** The place of the `}` that belongs to the `{` at [start]. Braces in strings do not count. */
    private fun endOf(text: String, start: Int): Int? {
        var depth = 0
        var quoted = false
        var at = start
        while (at < text.length) {
            when (text[at]) {
                '\\' -> if (quoted) at++
                '"' -> quoted = !quoted
                '{' -> if (!quoted) depth++
                '}' -> if (!quoted && --depth == 0) return at
            }
            at++
        }
        return null
    }

    /** A field, however the model spelled its name: "newTopic", "new_topic" and "New-Topic" are the same. The exact name wins. */
    fun JsonObject.field(vararg names: String): JsonElement? =
        names.firstNotNullOfOrNull { this[it] } ?: names.firstNotNullOfOrNull { name -> entries.firstOrNull { plain(it.key) == plain(name) }?.value }

    private fun plain(name: String) = name.lowercase().filter { it != '_' && it != '-' }

    /** Asks a second time when [parse] can do nothing with the first answer. */
    suspend fun <T : Any> completeParsed(model: ChatModel, system: String, messages: List<Message>, parse: (String) -> T?): T? {
        val first = model.text(system, messages)
        parse(first)?.let { return it }
        val again = listOf(Message(Role.Assistant, listOf(Part.Text(first)), Author.Ezer), Message(Role.User, listOf(Part.Text(JSON_ONLY)), Author.Ezer))
        return parse(model.text(system, messages + again))
    }

    private suspend fun ChatModel.text(system: String, messages: List<Message>) =
        complete(system, messages, emptyList()).parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
}
