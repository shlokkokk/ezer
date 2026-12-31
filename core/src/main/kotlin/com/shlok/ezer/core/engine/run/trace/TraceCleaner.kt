package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okio.ByteString.Companion.encodeUtf8

/**
 * Cleans the blocks of one request, in their order: a result is known by the call before it. Knows the shapes of all four protocols.
 * [images] are the pictures of the request, for their sizes.
 */
internal class TraceCleaner(private val verb: (String?) -> Verb?, images: List<Part.Image>) {
    private val images = images.iterator()

    /** Which tool a call id belongs to. */
    private val callers = HashMap<String, Verb?>()
    private var tooDeep = false
    private var tooLong = false

    fun clean(value: JsonElement): KeptText {
        tooDeep = false
        tooLong = false
        val text = any(value, 0).toString()
        return KeptText(text, if (tooDeep) Cut.NESTING else Cut.BLOCK_SIZE.takeIf { tooLong || text.length > TraceText.LONGEST })
    }

    private fun any(value: JsonElement, depth: Int): JsonElement = when {
        depth > DEEPEST -> JsonPrimitive(Cut.MARK).also { tooDeep = true }
        value is JsonArray -> JsonArray(value.map { any(it, depth + 1) })
        value is JsonObject -> item(value, depth)
        value is JsonPrimitive && value.isString -> JsonPrimitive(text(value.content))
        else -> value
    }

    private fun text(text: String): String = if (text.length <= LONGEST_TEXT) plain(text) else (start(text, LONGEST_TEXT) + Cut.MARK).also { tooLong = true }

    private fun item(item: JsonObject, depth: Int): JsonElement {
        val type = item.word("type")
        pictureIn(item, type)?.let { return picture(it) }
        if (type in THOUGHTS || type.equals("password", ignoreCase = true) || SECRET_FLAGS.any { item.word(it) == "true" }) return HIDDEN
        remember(item, type)
        return JsonObject(item.mapValues { (name, value) -> field(item, type, name, value, depth + 1) })
    }

    private fun pictureIn(item: JsonObject, type: String?): String? = when (type) {
        "input_image" -> item.word("image_url")
        "image_url" -> item.inner("image_url")?.word("url")
        "image" -> item.inner("source")?.word("data")
        else -> item.inner("inlineData")?.word("data")
    }

    /** Only its size and a print stay: enough to see that the same picture was sent twice. */
    private fun picture(data: String): JsonObject {
        val image = if (images.hasNext()) images.next() else null
        return buildJsonObject {
            put("type", "input_image")
            put("width", image?.width ?: 0)
            put("height", image?.height ?: 0)
            put("sha256", data.encodeUtf8().sha256().hex())
        }
    }

    private fun remember(item: JsonObject, type: String?) {
        val id = item.word("call_id") ?: item.word("id") ?: return
        val tool = when (type) {
            "function_call", "tool_use" -> item.word("name")
            "function" -> item.inner("function")?.word("name")
            else -> null
        }
        if (tool != null) callers[id] = verb(tool)
    }

    private fun field(item: JsonObject, type: String?, name: String, value: JsonElement, depth: Int): JsonElement {
        val tool = item.word("name")
        return when {
            Redactor.secretName(name) || name in THOUGHT_FIELDS || name.contains("base64", ignoreCase = true) -> HIDDEN
            name == "reasoning" && value !is JsonObject -> HIDDEN
            name == "arguments" && (type == "function_call" || tool != null) -> arguments(tool, value, depth)
            name == "input" && type == "tool_use" -> arguments(tool, value, depth)
            name == "args" && tool != null -> arguments(tool, value, depth)
            name == "output" && type == "function_call_output" -> result(callers[item.word("call_id")], value, depth)
            name == "content" && type == "tool_result" -> result(callers[item.word("tool_use_id")], value, depth)
            name == "content" && item.word("role") == "tool" -> result(callers[item.word("tool_call_id")], value, depth)
            name == "response" && tool != null && value is JsonObject && "content" in value ->
                JsonObject(value.mapValues { (inner, content) -> if (inner == "content") result(verb(tool), content, depth + 1) else any(content, depth + 1) })
            else -> any(value, depth)
        }
    }

    private fun arguments(tool: String?, value: JsonElement, depth: Int): JsonElement {
        val written = value.asText()
        val clean = any(read(Redactor.args(verb(tool), written ?: value.toString(), secretField = true)), depth)
        return if (written == null) clean else sameForm(written, clean)
    }

    /** An answer of the user is private as a whole. Some services wrap a result in blocks of text. */
    private fun result(tool: Verb?, value: JsonElement, depth: Int): JsonElement = when {
        tool == Verb.AskUser -> HIDDEN
        value is JsonArray -> JsonArray(value.map { block ->
            if (block is JsonObject && block.word("type") == "text") {
                JsonObject(block.mapValues { (name, inner) -> if (name == "text") resultText(tool, inner, depth + 1) else any(inner, depth + 1) })
            } else {
                any(block, depth + 1)
            }
        })
        else -> resultText(tool, value, depth)
    }

    private fun resultText(tool: Verb?, value: JsonElement, depth: Int): JsonElement {
        val written = value.asText()
        val content = if (written == null) value else read(written)
        val clean = any(if (content is JsonObject) Redactor.result(tool, content) else content, depth)
        return if (written == null) clean else sameForm(written, clean)
    }

    /** JSON that was a text stays a text, letter by letter when nothing in it had to go. */
    private fun sameForm(written: String, clean: JsonElement): JsonPrimitive = when {
        read(written) == clean -> JsonPrimitive(written)
        clean is JsonPrimitive && clean.isString -> clean
        else -> JsonPrimitive(clean.toString())
    }

    private fun read(text: String): JsonElement = try { Json.parseToJsonElement(text) } catch (e: SerializationException) { JsonPrimitive(text) }

    private fun JsonElement.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.word(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.inner(name: String): JsonObject? = this[name] as? JsonObject

    companion object {
        private const val DEEPEST = 32

        /** Leaves room for the names around it, so that a block with one long text stays whole JSON. */
        private const val LONGEST_TEXT = 32_000
        private const val HIDDEN_WORD = "[redacted]"
        private val HIDDEN = JsonPrimitive(HIDDEN_WORD)
        private val THOUGHTS = setOf("reasoning", "reasoning_content", "redacted_thinking", "thinking")
        private val THOUGHT_FIELDS = setOf("encrypted_content", "reasoning_content", "signature", "thinking", "thoughtSignature", "thought_signature")
        private val SECRET_FLAGS = listOf("isPassword", "password", "thought")
        private val FILE_IN_TEXT = Regex("""data:[^,\s"']{0,100};base64,[A-Za-z0-9+/=_-]+""", RegexOption.IGNORE_CASE)
        private val ADDRESS = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
        private val LOGIN_IN_ADDRESS = Regex("""(?<=://)[^/?#\s]*@""")
        private val LOGIN_HEADER = Regex("""\b(?:(?:proxy-)?authorization|(?:set-)?cookie)\s*:\s*[^\r\n]*""", RegexOption.IGNORE_CASE)
        private val NAMED_SECRET = Regex(
            """(\b(?:api[_-]?key|authorization|cookie|otp|passw(?:or)?d|pin|secret|session[_-]?id|token)\s*[=:]\s*)[^\s,;&]+""", RegexOption.IGNORE_CASE,
        )

        /** The clean start of a long text. It is cut between two words: half a key would not be known as one. */
        fun start(text: String, most: Int): String = text.take(most).let { plain(it.take(maxOf(0, it.indexOfLast(Char::isWhitespace)))) }

        /** Plain text without keys, codes, files and what stands behind the "?" of an address. */
        fun plain(text: String): String {
            val short = ADDRESS.replace(FILE_IN_TEXT.replace(text, "[attachment]")) { address ->
                val open = LOGIN_IN_ADDRESS.replace(address.value, "")
                val end = open.indexOfFirst { it == '?' || it == '#' }
                if (end < 0) open else "${open.take(end)}?$HIDDEN_WORD"
            }
            return Redactor.evidence(Redactor.pageData(NAMED_SECRET.replace(LOGIN_HEADER.replace(short, HIDDEN_WORD), "$1$HIDDEN_WORD")))
        }
    }
}
