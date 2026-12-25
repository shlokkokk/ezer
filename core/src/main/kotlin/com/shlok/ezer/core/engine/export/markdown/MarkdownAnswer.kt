package com.shlok.ezer.core.engine.export.markdown

import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.LinkReferenceDefinition
import org.commonmark.node.Node
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import java.util.BitSet

/**
 * An answer stays Markdown, but nothing in it can run. A real parser says what is code and what is a link. It reads the text with and
 * without tables, as readers differ there, and only what both call code counts as code.
 */
internal object MarkdownAnswer {
    private val parsers = listOf(emptyList(), listOf(TablesExtension.create())).map { extensions ->
        Parser.builder().extensions(extensions).includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
    }
    private const val MAX_ROUNDS = 4

    fun safe(answer: String): String {
        var text = answer.trimEnd('\n', '\r')
        // Making one thing harmless can wake up another that was inside of it, so it is read again until nothing is left to do.
        repeat(MAX_ROUNDS) {
            val trees = parsers.map { Findings(text, it.parse(text)) }
            val next = edit(text, trees)
            if (next == text) return closed(text, trees)
            text = next
        }
        val trees = parsers.map { Findings(text, it.parse(text)) }
        return if (trees.any { it.live } || trees[0].openFenceAt != trees[1].openFenceAt) MarkdownText.plain(text) else closed(text, trees)
    }

    private fun edit(text: String, trees: List<Findings>): String {
        val kept = trees[0].kept.apply { and(trees[1].kept) }
        val escaped = trees[0].brackets.apply { or(trees[1].brackets) }
        // One closing line cannot help both readings if only one of them sees the open fence, so it is no fence at all.
        val fences = trees.map { it.openFenceAt }
        if (fences[0] != fences[1]) fences.filterNotNull().forEach(escaped::set)
        return buildString(text.length + 16) {
            for (i in text.indices) {
                if (escaped[i]) append('\\')
                if (text[i] == '<' && !kept[i]) append("&lt;") else append(text[i])
            }
        }
    }

    /** An open fence would take in everything that follows in the file. */
    private fun closed(text: String, trees: List<Findings>): String = trees.firstNotNullOfOrNull { it.openFence }?.let { "$text\n$it" } ?: text

    private class Findings(private val text: String, document: Node) {
        /** Every `<` that may stay. */
        val kept = BitSet()

        /** Every `[` that starts a link to a refused address. */
        val brackets = BitSet()
        var live = false
        var openFence: String? = null
        var openFenceAt: Int? = null

        init {
            // No recursion: an answer can be nested deeper than the stack.
            var node: Node? = document.firstChild
            while (node != null) {
                look(node)
                var next: Node? = node.firstChild
                while (next == null && node != null && node !== document) {
                    next = node.next
                    if (next == null) node = node.parent
                }
                node = next
            }
            val last = document.lastChild
            if (last is FencedCodeBlock && last.closingFenceLength == null) {
                openFence = last.fenceCharacter.repeat(last.openingFenceLength)
                openFenceAt = start(last)?.let { text.indexOf(last.fenceCharacter, it) }
            }
        }

        private fun look(node: Node) {
            when (node) {
                is Code, is FencedCodeBlock, is IndentedCodeBlock -> node.sourceSpans.forEach { kept.set(it.inputIndex, minOf(text.length, it.inputIndex + it.length)) }
                is HtmlInline, is HtmlBlock -> live = true
                is Link -> link(node, MarkdownLinks.link(node.destination))
                is Image -> link(node, MarkdownLinks.image(node.destination))
                is LinkReferenceDefinition -> if (!MarkdownLinks.image(node.destination)) refuse(node) else keepAddress(node, start(node))
            }
        }

        private fun link(node: Node, allowed: Boolean) {
            val start = start(node) ?: return
            when {
                !allowed -> refuse(node)
                text.getOrNull(start) == '<' -> kept.set(start)
                else -> keepAddress(node, (node.lastChild?.let(::end) ?: start))
            }
        }

        private fun refuse(node: Node) {
            live = true
            val start = start(node) ?: return
            // An address in angle brackets has no `[`, and its `<` is not kept.
            val bracket = if (text.getOrNull(start) == '!') start + 1 else if (text.getOrNull(start) == '<') -1 else text.indexOf('[', start)
            if (bracket >= 0) brackets.set(bracket)
        }

        /** `[a](<b c>)`: the sign belongs to the address. */
        private fun keepAddress(node: Node, from: Int?) {
            val end = end(node) ?: return
            var i = from ?: return
            while (i < end - 1 && !(text[i] == ']' && (text[i + 1] == '(' || text[i + 1] == ':'))) i++
            i += 2
            while (i < end && text[i].isWhitespace()) i++
            if (i < end && text[i] == '<') kept.set(i)
        }

        private fun start(node: Node): Int? = node.sourceSpans.firstOrNull()?.inputIndex
        private fun end(node: Node): Int? = node.sourceSpans.lastOrNull()?.let { minOf(text.length, it.inputIndex + it.length) }
    }
}

/** Addresses that open a page, a mail or a call, and nothing that a reader could run. */
internal object MarkdownLinks {
    private val SCHEMES = setOf("http", "https", "mailto", "tel")
    private val PICTURE = Regex("""^data:image/(?:png|gif|jpeg|webp)[;,]""", RegexOption.IGNORE_CASE)

    fun link(address: String): Boolean {
        // Browsers skip these signs when they look for the scheme.
        val seen = address.filterNot { it <= ' ' || it.isISOControl() || Character.getType(it).toByte() == Character.FORMAT }
        val end = seen.indexOfFirst { it == ':' || it == '/' || it == '?' || it == '#' }
        return end < 0 || seen[end] != ':' || seen.substring(0, end).lowercase() in SCHEMES
    }

    fun image(address: String): Boolean = link(address) || PICTURE.containsMatchIn(address.trim())
}
