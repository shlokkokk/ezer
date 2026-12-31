package com.shlok.ezer.core.search

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

internal object HtmlReader {
    data class Read(val title: String, val text: String, val links: List<String>)

    private const val MAX_LINKS = 50
    private val DROP = "script, style, noscript, template, svg, canvas, iframe, nav, footer, aside, form, button, select, " +
        "[hidden], [aria-hidden=true], [role=navigation], [role=banner], [role=contentinfo]"
    private val BLOCKS = setOf(
        "p", "div", "section", "article", "main", "header", "blockquote", "figure", "figcaption", "table", "thead", "tbody",
        "tr", "ul", "ol", "dl", "dt", "dd", "hr", "address", "details", "summary",
    )

    fun read(doc: Document): Read {
        val title = doc.title().trim()
        doc.select(DROP).remove()
        val articles = doc.select("article")
        val root = articles.singleOrNull() ?: doc.selectFirst("main, [role=main]") ?: doc.body() ?: return Read(title, "", emptyList())
        val prose = StringBuilder()
        val blocks = mutableListOf<String>()
        render(root, prose, blocks)
        flushProse(prose, blocks)
        val links = root.select("a[href]").map { it.absUrl("href") }
            .filter { it.startsWith("http://") || it.startsWith("https://") }.distinct().take(MAX_LINKS)
        return Read(title, blocks.joinToString("\n\n"), links)
    }

    /** What is still to be written: a node, or the text that closes one. */
    private class Step(val node: Node?, val cell: Boolean = false, val close: String = "")

    /** Keeps its own stack: a page can be nested deeper than a call stack allows. */
    private fun render(root: Node, out: StringBuilder, blocks: MutableList<String>) {
        val todo = ArrayDeque(listOf(Step(root)))
        while (todo.isNotEmpty()) {
            val step = todo.removeLast()
            val cell = step.cell
            fun inside(node: Node, cell: Boolean, close: String = "") {
                if (close.isNotEmpty()) todo.addLast(Step(null, close = close))
                node.childNodes().asReversed().forEach { todo.addLast(Step(it, cell)) }
            }
            when (val node = step.node) {
                null -> out.append(step.close)
                is TextNode -> out.append(node.text())
                is Element -> {
                    val tag = node.normalName()
                    when {
                        tag == "br" -> out.append('\n')
                        tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6' -> {
                            out.append("\n\n").append("#".repeat(tag[1] - '0')).append(' ')
                            inside(node, cell, "\n\n")
                        }
                        tag == "li" -> {
                            out.append("\n- ")
                            inside(node, cell)
                        }
                        tag == "pre" -> {
                            val pre = node.wholeText()
                            if (pre.isNotBlank()) {
                                if (cell) out.append(pre)
                                else {
                                    flushProse(out, blocks)
                                    blocks += pre
                                }
                            }
                        }
                        tag == "td" || tag == "th" -> inside(node, cell = true, " | ")
                        tag in BLOCKS -> {
                            out.append('\n')
                            inside(node, cell, "\n")
                        }
                        else -> inside(node, cell)
                    }
                }
            }
        }
    }

    
    private fun flushProse(prose: StringBuilder, blocks: MutableList<String>) {
        val text = tidy(prose)
        if (text.isNotEmpty()) blocks += text
        prose.clear()
    }

    
    private fun tidy(raw: CharSequence): String {
        val lines = raw.lines().map { it.replace(SPACES, " ").trim().removeSuffix(" |").trim() }
        val out = StringBuilder()
        var blank = false
        for (line in lines) {
            if (line.isEmpty()) {
                blank = out.isNotEmpty()
                continue
            }
            if (blank) out.append('\n')
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
            blank = false
        }
        return out.toString()
    }

    private val SPACES = Regex("[ \\t\\u00A0]+")
}
