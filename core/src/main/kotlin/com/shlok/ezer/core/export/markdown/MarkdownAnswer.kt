package com.shlok.ezer.core.export.markdown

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
 * The answer stays Markdown, but nothing in it can run: no raw HTML, no link to a script. A Markdown parser says what is code and what is
 * a link, because every shortcut around it can be fooled.
 */
internal object MarkdownAnswer {
    // A reader that knows tables ends a code span at the edge of a cell, one that does not reads on. The answer has to be harmless in both.
    private val parsers = listOf(emptyList(), listOf(TablesExtension.create())).map {
        Parser.builder().extensions(it).includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
    }
    private const val MOST_ROUNDS = 8
    private val LINK_SCHEMES = setOf("http", "https", "mailto", "tel")
    private val PICTURE = Regex("^data:image/(?:png|gif|jpeg|webp)[;,]")

    fun safe(text: String): String {
        var out = text.lineSequence().joinToString("\n").trimEnd('\n')
        // A change can turn what follows from code into text, so the result is read again until nothing is left to change.
        repeat(MOST_ROUNDS) {
            val read = parsers.map { Found(out, it.parse(out)) }
            val signs = BitSet().apply { read.forEach { or(it.signs) } }
            // Open for one reader and text for the other: no end of it would suit both.
            if (read.distinctBy { it.missingFence }.size > 1) read.forEach { if (it.openFence >= 0) signs.set(it.openFence) }
            if (signs.isEmpty) return if (read.any { it.live }) blunt(out) else out + read.first().missingFence
            out = buildString(out.length + 16) {
                for (i in out.indices) if (!signs[i]) append(out[i]) else if (out[i] == '<') append("&lt;") else append('\\').append(out[i])
            }
        }
        return blunt(out)
    }

    /** Without these two signs there is no HTML and no link, whatever else the text holds. */
    private fun blunt(text: String): String = text.replace("<", "&lt;").replace("[", "&#91;").let { it + Found(it, parsers.first().parse(it)).missingFence }

    private class Found(private val text: String, document: Node) {
        /** Every `<` outside code, and the bracket that opens a link which is not harmless. */
        val signs = BitSet(text.length)
        var live = false
            private set
        private val open = (document.lastChild as? FencedCodeBlock)?.takeIf { it.closingFenceLength == null }

        /** The end of a code block that the answer leaves open. Without it, all that follows in the file would be code. */
        val missingFence: String = open?.let { "\n" + it.fenceCharacter.repeat(it.openingFenceLength) }.orEmpty()
        val openFence: Int = open?.let { text.indexOf(it.fenceCharacter, it.sourceSpans.first().inputIndex) } ?: -1

        init {
            var at = text.indexOf('<')
            while (at >= 0) {
                signs.set(at)
                at = text.indexOf('<', at + 1)
            }
            var node: Node? = document
            while (node != null) {
                visit(node)
                node = next(node, document)
            }
        }

        private fun next(node: Node, document: Node): Node? {
            node.firstChild?.let { return it }
            var up: Node? = node
            while (up != null && up !== document) {
                up.next?.let { return it }
                up = up.parent
            }
            return null
        }

        private fun visit(node: Node) {
            when (node) {
                is Code, is FencedCodeBlock, is IndentedCodeBlock -> node.sourceSpans.forEach { signs.clear(it.inputIndex, it.inputIndex + it.length) }
                is HtmlInline, is HtmlBlock -> live = true
                is Link -> link(node, node.destination)
                is Image -> link(node, node.destination)
                is LinkReferenceDefinition -> link(node, node.destination)
            }
        }

        private fun link(node: Node, address: String) {
            val start = node.sourceSpans.firstOrNull()?.inputIndex
            if (harmless(address, node is Image)) {
                if (node is Link && start != null && text[start] == '<') signs.clear(start)
                return
            }
            live = true
            val bracket = start?.let { text.indexOf('[', it) } ?: -1
            if (bracket >= 0 && text[start!!] != '<') signs.set(bracket)
        }
    }

    /** Browsers skip spaces and control characters in front of and inside the scheme. */
    private fun harmless(address: String, picture: Boolean): Boolean {
        val plain = address.filterNot { it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT }.lowercase()
        val scheme = plain.substringBefore(':', "").takeIf { s -> s.isNotEmpty() && s.none { it in "/?#" } } ?: return !plain.startsWith(':')
        return scheme in LINK_SCHEMES || picture && PICTURE.containsMatchIn(plain)
    }
}
