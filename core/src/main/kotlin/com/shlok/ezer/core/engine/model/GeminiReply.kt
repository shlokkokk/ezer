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

/** Reads a generateContent reply, whole or in pieces. */
internal class GeminiReply(private val ids: CallIds, private val preview: Preview) : ReplyReader() {
    private val thoughts = StringBuilder()
    private val calls = ArrayList<Part.ToolCall>()
    private var finish: String? = null
    private var usage: Usage? = null

    override val complete get() = finish != null

    override fun event(root: JsonObject): Boolean {
        for (part in parts(root)) {
            val call = part.obj("functionCall")
            val text = part.str("text").orEmpty()
            when {
                call != null -> calls += call(part, call, inStream = true)
                part.isThought() -> thoughts.append(text)
                else -> preview.add(text)
            }
        }
        // The numbers may come after the reason, or never.
        return complete && root.obj("usageMetadata") != null
    }

    override fun end(): ModelReply {
        val text = preview.end()
        return reply(buildList {
            if (thoughts.isNotEmpty()) add(Part.Thinking(thoughts.toString()))
            if (text.isNotEmpty()) add(Part.Text(text))
            addAll(calls)
        })
    }

    override fun whole(root: JsonObject): ModelReply {
        val parts = parts(root)
        if ((root["candidates"] as? JsonArray).isNullOrEmpty()) throw ModelError.BadResponse("missing candidates")
        val all = parts.mapNotNull { part ->
            val call = part.obj("functionCall")
            val text = part.str("text").orEmpty()
            when {
                call != null -> call(part, call, inStream = false).also { calls += it }
                text.isEmpty() -> null
                part.isThought() -> Part.Thinking(text)
                else -> Part.Text(text).also { preview.add(text) }
            }
        }
        preview.end()
        return reply(all)
    }

    private fun parts(root: JsonObject): List<JsonObject> {
        if (!root.obj("promptFeedback")?.str("blockReason").isNullOrEmpty()) throw ModelError.ContentRefused()
        root.obj("usageMetadata")?.let(::geminiUsage)?.let { usage = it }
        val candidate = root.objects("candidates").firstOrNull() ?: return emptyList()
        candidate.str("finishReason")?.takeIf { it.isNotEmpty() }?.let { finish = it }
        if (finish in REFUSED) throw ModelError.ContentRefused()
        return candidate.obj("content")?.objects("parts").orEmpty()
    }

    private fun JsonObject.isThought() = scalar("thought") == "true"

    private fun call(part: JsonObject, call: JsonObject, inStream: Boolean): Part.ToolCall =
        ids.call(call.str("id"), call.str("name"), argumentsOf(call["args"]), inStream, part.str("thoughtSignature"), withoutId = "gemini")

    private fun reply(parts: List<Part>): ModelReply = ModelReply(parts, when (finish) {
        "MAX_TOKENS" -> StopReason.MaxTokens
        // Some gateways leave the reason out of a whole answer.
        "STOP", null -> if (calls.isEmpty()) StopReason.EndTurn else StopReason.ToolUse
        else -> StopReason.Other
    }, usage)

    companion object {
        val REFUSED = setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "IMAGE_SAFETY")
    }
}

/** Google counts thoughts beside the answer, everybody else counts them in it. */
internal fun geminiUsage(from: JsonObject): Usage? {
    val thinking = from.count("thoughtsTokenCount")
    return usageOf(from.count("promptTokenCount"), (from.count("candidatesTokenCount") ?: 0) + (thinking ?: 0), from.count("cachedContentTokenCount"), thinking)
}
