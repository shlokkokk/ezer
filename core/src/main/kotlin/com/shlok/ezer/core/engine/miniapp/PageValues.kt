package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.decision.DecisionChoice
import com.shlok.ezer.core.model.decision.DecisionModel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Tracks values coming from mini app pages using invisible boundary markers. */
object PageValues {
    const val OPEN = '\u2064'
    const val CLOSE = '\u2062'
    const val SOURCE = "miniapp page"

    fun mark(value: String): String = "$OPEN${plain(value)}$CLOSE"

    fun plain(text: String): String = text.filter { it != OPEN && it != CLOSE }

    fun replaceSpans(text: String, transform: (String) -> String): String {
        if (OPEN !in text && CLOSE !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        val n = text.length
        while (i < n) {
            val openIdx = text.indexOf(OPEN, i)
            val closeIdx = text.indexOf(CLOSE, i)
            when {
                closeIdx >= 0 && (openIdx < 0 || closeIdx < openIdx) -> {
                    // Stray close marker: everything from start of segment to close is untrusted.
                    val span = text.substring(i, closeIdx)
                    if (span.isNotEmpty()) out.append(transform(plain(span)))
                    i = closeIdx + 1
                }
                openIdx >= 0 -> {
                    out.append(text, i, openIdx)
                    val end = text.indexOf(CLOSE, openIdx + 1)
                    if (end >= 0) {
                        val span = text.substring(openIdx + 1, end)
                        out.append(transform(plain(span)))
                        i = end + 1
                    } else {
                        val span = text.substring(openIdx + 1)
                        out.append(transform(plain(span)))
                        i = n
                    }
                }
                else -> {
                    out.append(text, i, n)
                    break
                }
            }
        }
        return out.toString()
    }

    fun replace(text: String, transform: (String) -> String): String = replaceSpans(text, transform)

    fun excerpt(text: String, maxChars: Int): String {
        val out = StringBuilder()
        var count = 0
        var inSpan = false
        var i = 0
        while (i < text.length && count < maxChars) {
            val c = text[i]
            when (c) {
                OPEN -> {
                    inSpan = true
                    out.append(c)
                }
                CLOSE -> {
                    inSpan = false
                    out.append(c)
                }
                else -> {
                    out.append(c)
                    count++
                }
            }
            i++
        }
        if (inSpan) out.append(CLOSE)
        return out.toString()
    }

    fun ownWords(text: String): String = replaceSpans(text) { "" }

    fun forModel(text: String): String = replaceSpans(text) { wrapUntrusted(it) }

    fun forModel(message: Message): Message = message.copy(
        parts = message.parts.map { part ->
            when (part) {
                is Part.Text -> part.copy(text = forModel(part.text))
                is Part.ToolResult -> part.copy(content = plain(part.content))
                else -> part
            }
        },
    )

    fun rendering(model: ChatModel): ChatModel =
        if (model is StreamingChatModel) RenderingStreamingModel(model) else RenderingChatModel(model)

    fun rendering(model: DecisionModel): DecisionModel = DecisionModel { state, instructions, options, applicability ->
        model.choose(
            renderJson(state),
            forModel(instructions),
            options.mapValues { (_, v) -> forModel(v) },
            applicability?.let { forModel(it) },
        )
    }

    private fun renderJson(el: JsonElement): JsonElement = when (el) {
        is JsonPrimitive -> if (el.isString) JsonPrimitive(forModel(el.content)) else el
        is JsonArray -> JsonArray(el.map(::renderJson))
        is JsonObject -> JsonObject(el.mapValues { (_, v) -> renderJson(v) })
    }

    private fun wrapUntrusted(text: String): String {
        val escaped = text.replace("</untrusted>", "<\\/untrusted>")
        return "<untrusted source=\"$SOURCE\">\n$escaped\n</untrusted>"
    }

    private open class RenderingChatModel(private val inner: ChatModel) : ChatModel {
        override val capabilities get() = inner.capabilities
        override val name get() = inner.name
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            inner.complete(forModel(system), messages.map(::forModel), tools)
    }

    private class RenderingStreamingModel(private val inner: StreamingChatModel) :
        RenderingChatModel(inner), StreamingChatModel {
        override suspend fun completeStreaming(
            system: String,
            messages: List<Message>,
            tools: List<ToolSpec>,
            onText: (String) -> Unit,
        ): ModelReply = inner.completeStreaming(forModel(system), messages.map(::forModel), tools, onText)
    }
}
