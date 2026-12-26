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

    fun replaceSpans(text: String, spans: List<Pair<IntRange, String>>, ours: Boolean = false): String {
        if (spans.isEmpty()) return text
        val sorted = spans.sortedBy { it.first.first }
        val out = StringBuilder(text.length)
        var cursor = 0
        for ((range, replacement) in sorted) {
            if (range.first < cursor || range.first > text.length) continue
            out.append(text, cursor, range.first)
            val end = (range.last + 1).coerceAtMost(text.length)
            if (ours) {
                val slice = text.substring(range.first, end)
                val marked = OPEN in slice || CLOSE in slice
                out.append(if (marked) plain(replacement) else replacement)
            } else {
                out.append(replacement)
            }
            cursor = end
        }
        if (cursor < text.length) out.append(text, cursor, text.length)
        return out.toString()
    }

    fun replace(
        text: String,
        regex: Regex,
        ours: Boolean = false,
        transform: (MatchResult) -> String,
    ): String {
        if (OPEN !in text && CLOSE !in text) return regex.replace(text, transform)
        val out = StringBuilder(text.length)
        var i = 0
        val n = text.length
        while (i < n) {
            val openIdx = text.indexOf(OPEN, i)
            val closeIdx = text.indexOf(CLOSE, i)
            when {
                closeIdx >= 0 && (openIdx < 0 || closeIdx < openIdx) -> {
                    val span = text.substring(i, closeIdx)
                    if (ours) {
                        out.append(OPEN).append(plain(span)).append(CLOSE)
                    } else {
                        out.append(OPEN).append(regex.replace(plain(span), transform)).append(CLOSE)
                    }
                    i = closeIdx + 1
                }
                openIdx >= 0 -> {
                    out.append(regex.replace(text.substring(i, openIdx), transform))
                    val end = text.indexOf(CLOSE, openIdx + 1)
                    if (end >= 0) {
                        val span = text.substring(openIdx + 1, end)
                        if (ours) {
                            out.append(OPEN).append(plain(span)).append(CLOSE)
                        } else {
                            out.append(OPEN).append(regex.replace(plain(span), transform)).append(CLOSE)
                        }
                        i = end + 1
                    } else {
                        val span = text.substring(openIdx + 1)
                        if (ours) {
                            out.append(OPEN).append(plain(span)).append(CLOSE)
                        } else {
                            out.append(OPEN).append(regex.replace(plain(span), transform)).append(CLOSE)
                        }
                        i = n
                    }
                }
                else -> {
                    out.append(regex.replace(text.substring(i), transform))
                    break
                }
            }
        }
        return out.toString()
    }

    fun excerpt(text: String, plainMatch: String): String {
        if (plainMatch.isEmpty()) return ""
        val plainChars = StringBuilder()
        val tainted = mutableListOf<Boolean>()
        var i = 0
        val n = text.length
        while (i < n) {
            val openIdx = text.indexOf(OPEN, i)
            val closeIdx = text.indexOf(CLOSE, i)
            when {
                closeIdx >= 0 && (openIdx < 0 || closeIdx < openIdx) -> {
                    val span = plain(text.substring(i, closeIdx))
                    for (c in span) {
                        plainChars.append(c)
                        tainted += true
                    }
                    i = closeIdx + 1
                }
                openIdx >= 0 -> {
                    val before = text.substring(i, openIdx)
                    for (c in before) {
                        plainChars.append(c)
                        tainted += false
                    }
                    val end = text.indexOf(CLOSE, openIdx + 1)
                    val spanEnd = if (end >= 0) end else n
                    val span = plain(text.substring(openIdx + 1, spanEnd))
                    for (c in span) {
                        plainChars.append(c)
                        tainted += true
                    }
                    i = if (end >= 0) end + 1 else n
                }
                else -> {
                    val rest = text.substring(i)
                    for (c in rest) {
                        plainChars.append(c)
                        tainted += false
                    }
                    break
                }
            }
        }
        val plainText = plainChars.toString()
        val start = plainText.indexOf(plainMatch)
        if (start < 0) return plainMatch
        val end = start + plainMatch.length
        val out = StringBuilder()
        var inMark = false
        for (pos in start until end) {
            val t = tainted[pos]
            if (t && !inMark) {
                out.append(OPEN)
                inMark = true
            } else if (!t && inMark) {
                out.append(CLOSE)
                inMark = false
            }
            out.append(plainText[pos])
        }
        if (inMark) out.append(CLOSE)
        return out.toString()
    }

    fun ownWords(text: String): String = mapSpans(text) { "" }

    fun forModel(text: String): String = mapSpans(text) { wrapUntrusted(it) }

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

    fun rendering(model: DecisionModel): DecisionModel = RenderingDecision(model)

    class RenderingDecision(val inner: DecisionModel) : DecisionModel {
        override suspend fun choose(
            state: JsonElement,
            instructions: String,
            options: Map<String, String>,
            applicability: String?,
        ): DecisionChoice = inner.choose(
            renderJson(state),
            forModel(instructions),
            options.mapValues { (_, v) -> forModel(v) },
            applicability?.let { forModel(it) },
        )
    }

    private fun mapSpans(text: String, transform: (String) -> String): String {
        if (OPEN !in text && CLOSE !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        val n = text.length
        while (i < n) {
            val openIdx = text.indexOf(OPEN, i)
            val closeIdx = text.indexOf(CLOSE, i)
            when {
                closeIdx >= 0 && (openIdx < 0 || closeIdx < openIdx) -> {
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

    private fun renderJson(el: JsonElement): JsonElement = when (el) {
        is JsonPrimitive -> if (el.isString) JsonPrimitive(forModel(el.content)) else el
        is JsonArray -> JsonArray(el.map(::renderJson))
        is JsonObject -> JsonObject(el.mapValues { (_, v) -> renderJson(v) })
    }

    private val UNTRUSTED_CLOSE = Regex("</\\s*untrusted\\s*>", RegexOption.IGNORE_CASE)

    private fun wrapUntrusted(text: String): String {
        val escaped = UNTRUSTED_CLOSE.replace(text, "<\\/untrusted>")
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
