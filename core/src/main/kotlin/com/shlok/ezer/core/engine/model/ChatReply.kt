package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.Usage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Reads an OpenAI-style chat reply, whole or in pieces. */
internal class ChatReply(private val endpoint: String, private val offered: Set<String>, private val ids: CallIds, private val preview: Preview) : ReplyReader() {
    private class Pieces(val index: String?) {
        var id = ""
        var name = ""
        val arguments = StringBuilder()
    }

    private val text = WrittenCalls(offered.ifEmpty { null }, preview::add)
    private val thoughts = StringBuilder()
    private val thoughtText = WrittenCalls(offered.ifEmpty { null }) { thoughts.append(it) }
    private var thoughtSource: String? = null
    private val calls = ArrayList<Pieces>()
    private var finish: String? = null
    private var anything = false
    private var closed = false
    private var usage: Usage? = null

    /** The service said that there are tool calls and then left them out. */
    var lostCalls = false
        private set

    override val complete get() = finish != null || (closed && anything)

    override fun done() { closed = true }

    override fun event(root: JsonObject): Boolean {
        val choice = root.objects("choices").firstOrNull()
        read(root, choice, choice?.obj("delta") ?: choice?.obj("message"))
        return false
    }

    override fun whole(root: JsonObject): ModelReply {
        val choice = root.objects("choices").firstOrNull() ?: throw ModelError.BadResponse("missing choices")
        read(root, choice, choice.obj("message") ?: throw ModelError.BadResponse("missing message"))
        return reply(inStream = false)
    }

    override fun end(): ModelReply = reply(inStream = true)

    private fun read(root: JsonObject, choice: JsonObject?, message: JsonObject?) {
        (root.obj("usage") ?: choice?.obj("usage"))?.let(::counts)?.let { usage = it }
        if (message != null) {
            if (choice?.str("finish_reason") == "content_filter" || !message.str("refusal").isNullOrEmpty()) throw ModelError.ContentRefused()
            thinking(message)
            val content = message["content"] as? JsonArray
            (content?.let { textOf(message.objects("content"), "text") } ?: message.str("content") ?: message.str("stringContent"))?.takeIf { it.isNotEmpty() }?.let {
                anything = true
                text.add(it)
            }
            for (piece in message.objects("tool_calls") + message.objects("toolCalls")) call(piece)
        }
        (choice?.str("finish_reason") ?: choice?.str("finishReason"))?.takeIf { it.isNotEmpty() }?.let { finish = it }
        if (finish == "content_filter") throw ModelError.ContentRefused()
    }

    /** Some services fill two fields with the same thoughts, so only the first source counts. */
    private fun thinking(message: JsonObject) {
        val found = listOf(ThoughtPlace.CONTENT, ThoughtPlace.PLAIN).firstNotNullOfOrNull { field -> message.str(field)?.takeIf { it.isNotEmpty() }?.let { field to it } }
            ?: message.objects("content").filter { it.str("type") == "thinking" }.joinToString("") { chunk -> chunk.str("thinking") ?: textOf(chunk.objects("thinking"), "text") }
                .takeIf { it.isNotEmpty() }?.let { ThoughtPlace.CHUNKS to it } ?: return
        val (source, thought) = found
        if (thoughtSource == null) thoughtSource = source
        if (source == thoughtSource) thoughtText.add(thought)
    }

    /**
     * Services number the pieces, or not, or give every call the number 0. Some repeat id and name with each piece, some send a new id
     * with each. A new call is one with a new number, or one with another id and a name.
     */
    private fun call(piece: JsonObject) {
        anything = true
        val index = piece.scalar("index")
        val id = piece.str("id").orEmpty()
        val function = piece.obj("function")
        val name = function?.str("name").orEmpty()
        val known = if (index == null) calls.lastOrNull() else calls.lastOrNull { it.index == index }
        val other = known != null && id.isNotEmpty() && name.isNotEmpty() && known.id.isNotEmpty() && known.id != id
        val call = if (known == null || other) Pieces(index).also { calls += it } else known
        if (call.id.isEmpty()) call.id = id
        if (name != call.name) call.name += name
        call.arguments.append(argumentsOf(function?.get("arguments")))
    }

    private fun counts(usage: JsonObject): Usage? {
        val hit = usage.count("prompt_cache_hit_tokens")
        val miss = usage.count("prompt_cache_miss_tokens")
        val input = usage.count("prompt_tokens") ?: usage.count("promptTokens") ?: if (hit != null && miss != null) hit + miss else null
        val cached = (usage.obj("prompt_tokens_details") ?: usage.obj("promptTokensDetails"))?.let { it.count("cached_tokens") ?: it.count("cachedTokens") }
        val reasoning = (usage.obj("completion_tokens_details") ?: usage.obj("completionTokensDetails"))?.let { it.count("reasoning_tokens") ?: it.count("reasoningTokens") }
        return usageOf(input, usage.count("completion_tokens") ?: usage.count("completionTokens"), listOfNotNull(cached, hit).maxOrNull(), reasoning)
    }

    private fun reply(inStream: Boolean): ModelReply {
        text.end()
        thoughtText.end()
        val cut = finish == "length"
        val real = calls.filterNot { cut && (it.id.isEmpty() || it.name.isEmpty()) }.map { ids.call(it.id, it.name, it.arguments.toString(), inStream) }
        // Without tools a written call helps nobody, neither as a call nor as text.
        // Some services do both: the field and the text. One wish must not be run twice.
        val known = real.map { it.name to it.arguments() }
        val written = text.calls.filterNot { offered.isEmpty() || it.name to soundObject(it.argsJson) in known }.map { Part.ToolCall(ids.new("leaked"), it.name, it.argsJson) }
        lostCalls = real.isEmpty() && written.isEmpty() && finish in TOOL_FINISHES
        val shown = preview.end().let { if (text.calls.isEmpty()) it else it.trim() }
        val thought = thoughts.toString().let { if (thoughtText.calls.isEmpty()) it else it.trim() }
        val parts = buildList {
            if (thought.isNotEmpty()) add(Part.Thinking(thought, ThoughtPlace(endpoint, thoughtSource.orEmpty()).write()))
            if (shown.isNotEmpty()) add(Part.Text(shown))
            addAll(real)
            addAll(written)
        }
        val stop = when {
            cut -> StopReason.MaxTokens
            written.isNotEmpty() || finish in TOOL_FINISHES -> StopReason.ToolUse
            finish == "stop" -> StopReason.EndTurn
            else -> if (real.isEmpty()) StopReason.Other else StopReason.ToolUse
        }
        return ModelReply(parts, stop, usage)
    }

    private companion object {
        val TOOL_FINISHES = setOf("tool_calls", "function_call")
    }
}
