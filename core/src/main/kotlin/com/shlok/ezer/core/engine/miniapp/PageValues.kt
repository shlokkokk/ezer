package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.engine.screen.Untrusted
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

/**
 * A page of a mini app can put its values into a goal, and they are not the words of the user.
 * Two characters nobody sees stand around each of them, so that every later step still knows.
 */
object PageValues {
    const val OPEN: Char = '\u2064'
    const val CLOSE: Char = '\u2062'
    const val SOURCE: String = "miniapp page"
    private val BLOCK = Regex("<untrusted(?: source=\"[^\"]*\")?>[\\s\\S]*?</untrusted>")

    private enum class Kind { Words, Value, Block }

    private class Piece(val kind: Kind, val text: String)

    private fun isMarked(text: String) = text.any { it == OPEN || it == CLOSE }

    fun mark(value: String): String = plain(value).let { if (it.isEmpty()) it else "$OPEN$it$CLOSE" }

    fun plain(text: String): String = if (isMarked(text)) text.filter { it != OPEN && it != CLOSE } else text

    /**
     * [text] in pieces. A mark without its partner makes everything on its side a value: a text that
     * was cut must not turn one into words of the user. A block that is marked as untrusted already stays whole.
     */
    private fun pieces(text: String): List<Piece> {
        val out = ArrayList<Piece>()
        var from = 0
        var at = 0
        fun words() { if (at > from) out += Piece(Kind.Words, text.substring(from, at)) }
        while (at < text.length) {
            val block = if (text[at] == '<') BLOCK.matchAt(text, at) else null
            when {
                block != null -> { words(); out += Piece(Kind.Block, plain(block.value)); from = block.range.last + 1; at = from }
                text[at] == CLOSE -> { out.clear(); out += Piece(Kind.Value, plain(text.substring(0, at))); from = ++at }
                text[at] == OPEN -> {
                    words()
                    val next = (at + 1 until text.length).firstOrNull { text[it] == OPEN || text[it] == CLOSE }
                    if (next == null || text[next] == OPEN) return out.apply { add(Piece(Kind.Value, plain(text.substring(at)))) }
                    out += Piece(Kind.Value, text.substring(at + 1, next))
                    from = next + 1
                    at = from
                }
                else -> at++
            }
        }
        words()
        return out
    }

    /** The plain text, and for each character whether a page wrote it. */
    private class Origins(val text: String, val fromPage: BooleanArray)

    private fun origins(text: String): Origins {
        val pieces = pieces(text)
        val plain = pieces.joinToString("") { it.text }
        val fromPage = BooleanArray(plain.length)
        pieces.fold(0) { at, piece -> (at + piece.text.length).also { if (piece.kind == Kind.Value) fromPage.fill(true, at, it) } }
        return Origins(plain, fromPage)
    }

    /** Puts text together again with marks where they belong. */
    private class Marked {
        private val out = StringBuilder()
        private var open = false

        fun add(c: Char, fromPage: Boolean) {
            if (fromPage != open) out.append(if (fromPage) OPEN else CLOSE)
            open = fromPage
            out.append(c)
        }

        fun done(): String = (if (open) out.append(CLOSE) else out).toString()
    }

    /**
     * Puts new text in place of [spans], which count in the plain text. The new text counts as from the
     * page when anything it stands for was, unless it is one of [ours], like a stand-in for a secret.
     */
    fun replaceSpans(text: String, spans: List<Pair<IntRange, String>>, ours: Boolean = false): String {
        if (spans.isEmpty()) return text
        val inOrder = spans.filterNot { it.first.isEmpty() }.sortedBy { it.first.first }
        if (!isMarked(text)) return StringBuilder(text).apply { for ((range, new) in inOrder.asReversed()) replace(range.first, range.last + 1, new) }.toString()
        val old = origins(text)
        val out = Marked()
        var at = 0
        for ((range, new) in inOrder) {
            while (at < range.first) out.add(old.text[at], old.fromPage[at++])
            val fromPage = !ours && range.any { old.fromPage[it] }
            for (c in new) out.add(c, fromPage)
            at = range.last + 1
        }
        while (at < old.text.length) out.add(old.text[at], old.fromPage[at++])
        return out.done()
    }

    /** Like [Regex.replace], and finds text also where a mark is in the middle of it. */
    fun replace(text: String, regex: Regex, ours: Boolean = false, transform: (MatchResult) -> String): String =
        if (!isMarked(text)) regex.replace(text, transform)
        else replaceSpans(text, regex.findAll(plain(text)).map { it.range to (it.value to transform(it)) }.filter { (_, change) -> change.first != change.second }.map { (range, change) -> range to change.second }.toList(), ours)

    /** [part], which was taken from the plain text of [text], with its marks. */
    fun excerpt(text: String, part: String): String {
        if (part.isEmpty() || !isMarked(text)) return part
        val whole = origins(text)
        val start = whole.text.indexOf(part)
        if (start < 0) return part
        return Marked().also { out -> part.forEachIndexed { i, c -> out.add(c, whole.fromPage[start + i]) } }.done()
    }

    /** What the user said, without the values of a page. */
    fun ownWords(text: String): String = if (isMarked(text)) pieces(text).filter { it.kind != Kind.Value }.joinToString("") { it.text } else text

    /** For a model the values are marked in words, as it does not know the characters. */
    fun forModel(text: String): String = if (isMarked(text)) pieces(text).joinToString("") { if (it.kind == Kind.Value) Untrusted.wrap(it.text, SOURCE) else it.text } else text

    fun forModel(message: Message): Message {
        fun changed(part: Part): Part = when {
            part is Part.Text && isMarked(part.text) -> part.copy(text = forModel(part.text))
            // The result of a tool is marked as a whole.
            part is Part.ToolResult && isMarked(part.content) -> part.copy(content = plain(part.content))
            else -> part
        }
        val parts = message.parts.map(::changed)
        return if (parts.indices.all { parts[it] === message.parts[it] }) message else message.copy(parts = parts)
    }

    private fun forModel(json: JsonElement): JsonElement = when (json) {
        is JsonObject -> JsonObject(json.mapValues { (_, v) -> forModel(v) })
        is JsonArray -> JsonArray(json.map(::forModel))
        is JsonPrimitive -> if (json.isString && isMarked(json.content)) JsonPrimitive(forModel(json.content)) else json
    }

    /** [model], which gets every text the way [forModel] writes it. */
    fun rendering(model: ChatModel): ChatModel = if (model is StreamingChatModel) RenderingStreaming(model) else Rendering(model)

    fun rendering(model: DecisionModel): DecisionModel = RenderingDecision(model)

    class RenderingDecision internal constructor(val inner: DecisionModel) : DecisionModel {
        override suspend fun choose(state: JsonElement, instructions: String, options: Map<String, String>, applicability: String?): DecisionChoice =
            inner.choose(forModel(state), forModel(instructions), options.mapValues { (_, words) -> forModel(words) }, applicability?.let { forModel(it) })
    }

    private open class Rendering(private val inner: ChatModel) : ChatModel {
        override val name: String get() = inner.name
        override val capabilities get() = inner.capabilities

        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = inner.complete(forModel(system), messages.map { forModel(it) }, tools)
    }

    private class RenderingStreaming(private val inner: StreamingChatModel) : Rendering(inner), StreamingChatModel {
        override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
            inner.completeStreaming(forModel(system), messages.map { forModel(it) }, tools, onText)
    }
}
