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

/** Reads a reply of the Messages API, whole or as events. */
internal class AnthropicReply(private val endpoint: String, private val ids: CallIds, private val preview: Preview) : ReplyReader() {
    private class Block(val start: JsonObject) {
        val type = start.str("type")
        val text = StringBuilder(start.str("text") ?: start.str("thinking") ?: "")
        var signature = start.str("signature").orEmpty()
        val arguments = StringBuilder()
    }

    private val blocks = LinkedHashMap<String, Block>()
    private var stop: String? = null
    private var input: Int? = null
    private var output: Int? = null
    private var cacheRead: Int? = null
    private var cacheWritten: Int? = null

    override val complete get() = stop != null

    override fun whole(root: JsonObject): ModelReply {
        if (root["content"] !is JsonArray) throw ModelError.BadResponse("missing content")
        stop = root.str("stop_reason") ?: ""
        if (stop == REFUSED) throw ModelError.ContentRefused()
        counts(root)
        root.objects("content").forEachIndexed { index, block -> begin(index.toString(), block) }
        preview.end()
        return reply(blocks.values.mapNotNull { part(it, inStream = false) })
    }

    override fun event(root: JsonObject): Boolean {
        val index = root.scalar("index").orEmpty()
        when (root.str("type")) {
            "message_start" -> root.obj("message")?.let(::counts)
            "content_block_start" -> root.obj("content_block")?.let { begin(index, it) }
            "content_block_delta" -> root.obj("delta")?.let { more(blocks[index] ?: return false, it) }
            "message_delta" -> {
                counts(root)
                root.obj("delta")?.str("stop_reason")?.let { stop = it }
                if (stop == REFUSED) throw ModelError.ContentRefused()
            }
            "message_stop" -> {
                stop = stop ?: ""
                return true
            }
        }
        return false
    }

    override fun end(): ModelReply {
        val text = preview.end()
        val parts = blocks.values.filter { it.type != "text" }.mapNotNull { part(it, inStream = true) }
        val calls = parts.filterIsInstance<Part.ToolCall>()
        return reply(parts - calls.toSet() + listOfNotNull(text.takeIf { it.isNotEmpty() }?.let { Part.Text(it) }) + calls)
    }

    private fun begin(index: String, start: JsonObject) {
        val block = Block(start).also { blocks[index] = it }
        if (block.type == "text" && block.text.isNotEmpty()) preview.add(block.text.toString())
    }

    private fun more(block: Block, delta: JsonObject) {
        when (delta.str("type")) {
            "text_delta" -> delta.str("text")?.let { preview.add(it) }
            "thinking_delta" -> delta.str("thinking")?.let { block.text.append(it) }
            "signature_delta" -> delta.str("signature")?.let { block.signature += it }
            "input_json_delta" -> delta.str("partial_json")?.let { block.arguments.append(it) }
        }
    }

    private fun part(block: Block, inStream: Boolean): Part? = when (block.type) {
        "text" -> Part.Text(block.text.toString()).takeIf { it.text.isNotEmpty() }
        "thinking" -> Part.Thinking(block.text.toString(), block.signature.takeIf { it.isNotEmpty() }?.let { SignedThought.signature(endpoint, it) })
            .takeIf { it.text.isNotEmpty() || it.opaque != null }
        "redacted_thinking" -> Part.Thinking("", SignedThought.redacted(endpoint, block.start.str("data").orEmpty()))
        "tool_use" -> ids.call(block.start.str("id"), block.start.str("name"), block.arguments.toString().ifBlank { argumentsOf(block.start["input"]) }, inStream)
        else -> null
    }

    /** The numbers at the end complete and correct those of the start. */
    private fun counts(from: JsonObject) {
        val usage = from.obj("usage") ?: return
        input = usage.count("input_tokens") ?: input
        output = usage.count("output_tokens") ?: output
        cacheRead = usage.count("cache_read_input_tokens") ?: cacheRead
        cacheWritten = usage.count("cache_creation_input_tokens") ?: cacheWritten
    }

    private fun usage(): Usage? = usageOf(input?.let { it + (cacheRead ?: 0) + (cacheWritten ?: 0) }, output, cacheRead, null)

    private fun reply(parts: List<Part>): ModelReply {
        val reason = when (stop) {
            "end_turn", "stop_sequence" -> StopReason.EndTurn
            "tool_use" -> StopReason.ToolUse
            // Both cut the reply off, maybe in the middle of a tool call.
            "max_tokens", "model_context_window_exceeded" -> StopReason.MaxTokens
            else -> StopReason.Other
        }
        return ModelReply(parts, reason, usage())
    }

    private companion object {
        const val REFUSED = "refusal"
    }
}
