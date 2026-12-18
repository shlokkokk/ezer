package com.shlok.ezer.core.miniapp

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
import com.shlok.ezer.core.screen.observation.Untrusted

object PageValues {
    const val OPEN = '\u2064'  // INVISIBLE PLUS
    const val CLOSE = '\u2062' // INVISIBLE TIMES

    
    const val SOURCE = "miniapp page"

    private val MARK = Regex("""[\u2064\u2062]""")

    
    private val TOKEN = Regex("""<untrusted(?: source="[^"]*")?>[\s\S]*?</untrusted>|\u2064[^\u2064\u2062]*\u2062|[\u2064\u2062]""")

    
    private sealed interface Piece { val text: String }
    private data class Words(override val text: String) : Piece
    private data class Value(override val text: String) : Piece
    private data class Block(override val text: String) : Piece

    private fun pieces(text: String): List<Piece> {
        val out = mutableListOf<Piece>()
        var at = 0
        for (m in TOKEN.findAll(text)) {
            if (m.range.first > at) out += Words(text.substring(at, m.range.first))
            val v = m.value
            when {
                v[0] == '<' -> out += Block(plain(v))
                v.length > 1 -> out += Value(v.substring(1, v.length - 1))
                v[0] == OPEN -> {
                    out += Value(plain(text.substring(m.range.last + 1)))
                    return out
                }
                else -> {
                    out.clear()
                    out += Value(plain(text.substring(0, m.range.first)))
                }
            }
            at = m.range.last + 1
        }
        if (at < text.length) out += Words(text.substring(at))
        return out
    }

    private fun marked(text: String) = OPEN in text || CLOSE in text

    
    fun mark(value: String): String {
        val v = plain(value)
        return if (v.isEmpty()) v else "$OPEN$v$CLOSE"
    }

    
    fun plain(text: String): String = if (marked(text)) MARK.replace(text, "") else text

    
    private fun valueFlags(text: String): Pair<String, BooleanArray> {
        val ps = pieces(text)
        val words = ps.joinToString("") { it.text }
        val flags = BooleanArray(words.length)
        var at = 0
        for (p in ps) {
            if (p is Value) flags.fill(true, at, at + p.text.length)
            at += p.text.length
        }
        return words to flags
    }

    
    private fun render(words: CharSequence, flags: BooleanArray): String = buildString(words.length + 8) {
        var inside = false
        for (i in words.indices) {
            if (flags[i] != inside) { append(if (flags[i]) OPEN else CLOSE); inside = flags[i] }
            append(words[i])
        }
        if (inside) append(CLOSE)
    }

    
    fun replaceSpans(text: String, spans: List<Pair<IntRange, String>>, ours: Boolean = false): String {
        if (spans.isEmpty()) return text
        val sorted = spans.filter { !it.first.isEmpty() }.sortedBy { it.first.first }
        if (!marked(text)) {
            var out = text
            sorted.asReversed().forEach { (r, s) -> out = out.replaceRange(r, s) }
            return out
        }
        val (words, flags) = valueFlags(text)
        val outWords = StringBuilder()
        val outFlags = ArrayList<Boolean>()
        var at = 0
        for ((r, s) in sorted) {
            for (i in at until r.first) { outWords.append(words[i]); outFlags += flags[i] }
            val value = !ours && (r.first..r.last).any { flags[it] }
            outWords.append(s); repeat(s.length) { outFlags += value }
            at = r.last + 1
        }
        for (i in at until words.length) { outWords.append(words[i]); outFlags += flags[i] }
        return render(outWords, outFlags.toBooleanArray())
    }

    
    fun replace(text: String, regex: Regex, ours: Boolean = false, transform: (MatchResult) -> String): String {
        if (!marked(text)) return regex.replace(text, transform)
        return replaceSpans(text, regex.findAll(plain(text)).mapNotNull { m -> transform(m).takeIf { it != m.value }?.let { m.range to it } }.toList(), ours)
    }

    
    fun excerpt(text: String, part: String): String {
        if (!marked(text) || part.isEmpty()) return part
        val (words, flags) = valueFlags(text)
        val i = words.indexOf(part)
        if (i < 0) return part
        return render(part, flags.copyOfRange(i, i + part.length))
    }

    
    fun ownWords(text: String): String =
        if (!marked(text)) text else pieces(text).filter { it !is Value }.joinToString("") { it.text }

    
    fun forModel(text: String): String {
        if (!marked(text)) return text
        return pieces(text).joinToString("") { if (it is Value) Untrusted.wrap(it.text, SOURCE) else it.text }
    }

    
    fun forModel(message: Message): Message {
        if (message.parts.none { it is Part.Text && marked(it.text) || it is Part.ToolResult && marked(it.content) }) return message
        return message.copy(parts = message.parts.map { p ->
            when (p) {
                is Part.Text -> p.copy(text = forModel(p.text))
                is Part.ToolResult -> p.copy(content = plain(p.content))
                else -> p
            }
        })
    }

    
    fun rendering(model: ChatModel): ChatModel =
        if (model is StreamingChatModel) RenderingStreamingModel(model) else RenderingModel(model)

    
    fun rendering(model: DecisionModel): DecisionModel = RenderingDecision(model)

    
    class RenderingDecision internal constructor(val inner: DecisionModel) : DecisionModel {
        override suspend fun choose(
            state: JsonElement, instructions: String, options: Map<String, String>, applicability: String?,
        ): DecisionChoice = inner.choose(forModel(state), forModel(instructions), options.mapValues { forModel(it.value) }, applicability?.let(::forModel))
    }

    private fun forModel(json: JsonElement): JsonElement = when (json) {
        is JsonObject -> JsonObject(json.mapValues { forModel(it.value) })
        is JsonArray -> JsonArray(json.map(::forModel))
        is JsonPrimitive -> if (json.isString && marked(json.content)) JsonPrimitive(forModel(json.content)) else json
    }

    private open class RenderingModel(private val inner: ChatModel) : ChatModel {
        override val capabilities get() = inner.capabilities
        override val name: String get() = inner.name
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            inner.complete(forModel(system), messages.map(::forModel), tools)
    }

    private class RenderingStreamingModel(private val inner: StreamingChatModel) : RenderingModel(inner), StreamingChatModel {
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply = inner.completeStreaming(forModel(system), messages.map(::forModel), tools, onText)
    }
}
