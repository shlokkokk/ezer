package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.Usage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Reads a reply of the Responses API. */
internal class ResponsesReply(private val ids: CallIds, private val preview: Preview) : ReplyReader() {
    private val items = ArrayList<JsonObject>()
    private var final: JsonObject? = null

    override val complete get() = final != null

    /** A failed reply without a reason is a failure all the same. */
    override fun errorIn(root: JsonObject): JsonElement? = when {
        root.str("type") == "error" -> root["error"]?.takeUnless(ErrorText::isEmpty) ?: root
        root.str("type") == "response.failed" -> root.obj("response")?.get("error").orFailed()
        root.str("status") == "failed" -> root["error"].orFailed()
        else -> root["error"]
    }

    private fun JsonElement?.orFailed(): JsonElement = this?.takeUnless(ErrorText::isEmpty) ?: JsonPrimitive("The service could not finish the reply")

    override fun event(root: JsonObject): Boolean {
        when (root.str("type")) {
            "response.output_text.delta" -> root.str("delta")?.let(preview::add)
            "response.output_item.done" -> root.obj("item")?.let { items += it }
            "response.completed", "response.incomplete" -> final = root.obj("response") ?: JsonObject(emptyMap())
        }
        return complete
    }

    override fun whole(root: JsonObject): ModelReply {
        if (root["output"] !is JsonArray) throw ModelError.BadResponse("missing output")
        final = root
        return reply(inStream = false)
    }

    override fun end(): ModelReply = reply(inStream = true)

    private fun reply(inStream: Boolean): ModelReply {
        val response = final ?: throw ModelError.StreamCut()
        val output = items.ifEmpty { response.objects("output") }
        val reason = response.obj("incomplete_details")?.str("reason")
        val messages = output.filter { it.str("type") == "message" }.flatMap { it.objects("content") }
        if (reason == "content_filter" || messages.any { it.str("type") == "refusal" }) throw ModelError.ContentRefused()

        val spoken = textOf(messages, "output_text")
        if (preview.isEmpty()) preview.add(spoken)
        val text = preview.end().let { spoken.ifEmpty { it } }
        val summary = output.filter { it.str("type") == "reasoning" }.flatMap { it.objects("summary") }.mapNotNull { it.str("text") }.filter { it.isNotEmpty() }.joinToString("\n\n")
        val wanted = output.filter { it.str("type") == "function_call" }
        val cut = reason == "max_output_tokens" || wanted.any { it.str("status") == "incomplete" }
        val secret = output.filter(EncryptedThoughts::isOne).ifEmpty { null }?.let(EncryptedThoughts::write)
        val calls = wanted.filterNot { cut && (it.str("call_id").isNullOrEmpty() || it.str("name").isNullOrEmpty()) }
            .mapIndexed { index, call -> ids.call(call.str("call_id"), call.str("name"), argumentsOf(call["arguments"]), inStream, secret.takeIf { index == 0 }) }
        val stop = when {
            cut -> StopReason.MaxTokens
            calls.isNotEmpty() -> StopReason.ToolUse
            reason != null -> StopReason.Other
            else -> StopReason.EndTurn
        }
        return ModelReply(listOfNotNull(summary.ifEmpty { null }?.let { Part.Thinking(it) }, text.ifEmpty { null }?.let { Part.Text(it) }) + calls, stop, response.obj("usage")?.let(::counts))
    }

    private fun counts(usage: JsonObject): Usage? = usageOf(
        usage.count("input_tokens"), usage.count("output_tokens"),
        usage.obj("input_tokens_details")?.count("cached_tokens"), usage.obj("output_tokens_details")?.count("reasoning_tokens"),
    )
}
