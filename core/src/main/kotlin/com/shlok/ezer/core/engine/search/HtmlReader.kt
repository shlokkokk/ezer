package com.shlok.ezer.core.engine.search

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeFilter.FilterResult
import org.jsoup.select.NodeTraversor

/** The main text of an HTML page. Walks without recursion, so no nesting is too deep. */
internal object HtmlReader {
    /** [needsScripts]: the little text there is only stands in for what a script would show. */
    class Read(val text: String, val links: List<String>, val needsScripts: Boolean)

    fun read(document: Document): Read {
        val base = document.baseUri().toHttpUrlOrNull()
        val body = document.selectFirst("body") ?: document
        val main = document.selectFirst("main, [role=main]")
        val article = document.getElementsByTag("article").singleOrNull()
        val best = pick(area(article, base), area(main, base)) { area(body, base) }
        return Read(best.text, best.links.toList(), needsScripts(document, best.text))
    }

    private fun area(root: Element?, base: HttpUrl?): Walk? {
        if (root == null || root.parents().any { hidden(it) }) return null
        val plain = Walk(base, forms = false).over(root)
        // Some sites put the whole page into one form. A search box or a comment form is small beside the text.
        val all = Walk(base, forms = true).over(root)
        return if (all.text.length > 3 * plain.text.length) all else plain
    }

    /** The narrowest area, unless it is only a teaser beside the real text or empty. */
    private fun pick(article: Walk?, main: Walk?, body: () -> Walk?): Walk {
        val inner = listOfNotNull(article, main).filter { it.text.isNotEmpty() }
        if (inner.size == 2) return if (article!!.text.length * 2 < main!!.text.length) main else article
        val only = inner.singleOrNull()
        if (only != null && (only === main || only.text.length >= SHORT)) return only
        val whole = body() ?: return only ?: Walk(null, forms = false)
        return if (only != null && whole.text.length < 4 * only.text.length) only else whole
    }

    private fun needsScripts(document: Document, text: String): Boolean {
        if (text.isEmpty()) return true
        if (text.length >= SHORT) return false
        // A noscript with nothing but a counting pixel says nothing about the page.
        return document.getElementsByTag("noscript").any { it.hasText() } ||
            document.getElementsByTag("script").sumOf { it.data().length } > text.length
    }

    private fun hidden(e: Element): Boolean = e.hasAttr("hidden") || e.attr("aria-hidden").equals("true", true) ||
        (e.hasAttr("style") && HIDDEN_STYLE.containsMatchIn(e.attr("style")))

    private class Walk(private val base: HttpUrl?, private val forms: Boolean) : NodeFilter {
        private val out = TextLayout()
        val links = LinkedHashSet<String>()
        val text: String by lazy { out.finish() }
        private var pre = 0
        private var cells = 0
        private var root: Element? = null

        fun over(start: Element) = apply {
            root = start
            NodeTraversor.filter(this, start)
        }

        override fun head(node: Node, depth: Int): FilterResult {
            if (node is TextNode) words(node.wholeText)
            if (node !is Element) return FilterResult.CONTINUE
            val tag = node.normalName()
            if (node !== root && (tag in SKIPPED || (tag == "form" && !forms) || node.attr("role").lowercase() in SKIPPED_ROLES || hidden(node))) {
                return FilterResult.SKIP_ENTIRELY
            }
            when {
                tag == "a" -> link(node.attr("href"))
                tag == "br" -> if (inCode()) out.code("\n") else out.edge()
                tag == "hr" -> out.apart()
                tag in HEADINGS -> { out.apart(); out.lead("#".repeat(tag[1] - '0') + " ") }
                tag == "li" -> { out.edge(); out.lead("- ") }
                tag == "tr" -> out.row()
                tag == "td" || tag == "th" -> { cells++; out.cellStart() }
                tag == "pre" -> if (pre++ == 0) { if (cells == 0) out.codeStart() else out.edge() }
                tag in BLOCKS -> if (!inCode()) out.edge()
            }
            return FilterResult.CONTINUE
        }

        override fun tail(node: Node, depth: Int): FilterResult {
            val tag = (node as? Element)?.normalName() ?: return FilterResult.CONTINUE
            when {
                tag in HEADINGS -> { out.lead(""); out.apart() }
                tag == "li" -> out.lead("")
                tag == "tr" -> out.rowEnd()
                tag == "td" || tag == "th" -> { cells--; out.cellEnd(inside = cells > 0) }
                tag == "pre" -> if (--pre == 0) { if (cells == 0) out.codeEnd() else out.edge() }
                tag in BLOCKS -> if (!inCode()) out.edge()
            }
            return FilterResult.CONTINUE
        }

        private fun inCode() = pre > 0 && cells == 0

        private fun words(text: String) = when {
            pre == 0 -> out.words(text)
            cells == 0 -> out.code(text)
            else -> text.split('\n').forEachIndexed { i, line ->
                if (i > 0) out.edge()
                out.words(line)
            }
        }

        private fun link(href: String) {
            if (links.size >= MAX_LINKS || href.isBlank() || href.trimStart().startsWith("#")) return
            (if (base != null) base.resolve(href.trim()) else href.trim().toHttpUrlOrNull())?.let { links += "$it" }
        }
    }

    private const val SHORT = 200
    private const val MAX_LINKS = 50
    private val HIDDEN_STYLE = Regex("""(^|[;\s])(display\s*:\s*none|visibility\s*:\s*hidden)""", RegexOption.IGNORE_CASE)
    private val SKIPPED = setOf(
        "script", "style", "noscript", "template", "svg", "canvas", "iframe", "nav", "footer", "aside", "button", "select", "textarea", "head",
    )
    private val SKIPPED_ROLES = setOf("navigation", "banner", "contentinfo")
    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val BLOCKS = setOf(
        "address", "article", "blockquote", "body", "center", "dd", "details", "dialog", "dir", "div", "dl", "dt", "fieldset", "figcaption",
        "figure", "form", "header", "hgroup", "main", "menu", "ol", "p", "section", "summary", "table", "ul", "caption",
    )
}
