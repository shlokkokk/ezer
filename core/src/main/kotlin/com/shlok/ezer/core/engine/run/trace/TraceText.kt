package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.ByteString.Companion.encodeUtf8

/** A part of a request. [print] tells whether it changed since the last request. It is made from the real text, so it never leaves the memory. */
internal class RequestBlock(val path: String, val print: String, val text: String, val cut: String?)

/** [cut] says why a piece is missing. */
internal class KeptText(val text: String, val cut: String?)

/** Turns what goes to a model and comes back into something that may be kept: no secrets, no pictures, no hidden thoughts. */
internal class TraceText(private val verb: (String?) -> Verb?) {
    /** The settings first, then the rules, the tools and the talk: in the order in which services keep a request for the next one. */
    fun blocks(body: JsonObject, messages: List<Message>, protocol: ModelProtocol): List<RequestBlock> {
        val cleaner = TraceCleaner(verb, messages.flatMap { it.parts }.filterIsInstance<Part.Image>())
        val rules = RULES[protocol]
        val talk = TALK.getValue(protocol)
        fun block(path: String, value: JsonElement): RequestBlock {
            val clean = cleaner.clean(value)
            return RequestBlock(path, value.toString().encodeUtf8().sha256().hex(), clean.text.takeWhole(LONGEST), clean.cut)
        }
        fun list(name: String) = (body[name] as? JsonArray).orEmpty().mapIndexed { i, item -> block("$name[$i]", item) }
        return body.filterKeys { it != rules && it != TOOLS && it != talk }.map { (name, value) -> block(name, value) } +
            listOfNotNull(rules?.let { name -> body[name]?.let { block(name, it) } }) + list(TOOLS) + list(talk)
    }

    fun reply(reply: ModelReply): KeptText {
        val cleaner = TraceCleaner(verb, emptyList())
        val lines = StringBuilder()
        var cut: String? = null
        for (part in reply.parts) {
            val line = when (part) {
                is Part.Text -> JsonPrimitive(part.text)
                is Part.ToolCall -> buildJsonObject {
                    put("type", "function_call")
                    put("name", part.name)
                    put("call_id", part.id)
                    put("arguments", part.argsJson)
                }
                else -> continue
            }
            val clean = cleaner.clean(line)
            lines.append(clean.text).append('\n')
            cut = clean.cut ?: cut
            if (lines.length > LONGEST) {
                cut = cut ?: Cut.BLOCK_SIZE
                break
            }
        }
        return if (cut == null) KeptText(lines.toString(), null) else KeptText("${lines.toString().takeWhole(LONGEST)}\n${Cut.MARK}", cut)
    }

    /** What a service said when it refused. */
    fun error(body: String): KeptText =
        if (body.length <= LONGEST) KeptText(TraceCleaner.plain(body), null) else KeptText("${TraceCleaner.start(body, LONGEST)}\n${Cut.MARK}", Cut.BLOCK_SIZE)

    companion object {
        const val LONGEST = 32_768
        private const val TOOLS = "tools"
        private val RULES = mapOf(ModelProtocol.Responses to "instructions", ModelProtocol.Messages to "system", ModelProtocol.GenerateContent to "systemInstruction")
        private val TALK = mapOf(
            ModelProtocol.ChatCompletions to "messages", ModelProtocol.Messages to "messages",
            ModelProtocol.Responses to "input", ModelProtocol.GenerateContent to "contents",
        )
        private val NAME = Regex("[A-Za-z0-9_.:/-]{1,96}")

        /** A name for the list. Anything that is not a plain name could hold private words. */
        fun name(name: String): String = name.takeIf { NAME.matches(it) && TraceCleaner.plain(it) == it } ?: "other"
    }
}
