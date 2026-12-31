package com.shlok.ezer.core.engine.export.markdown

import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.*
import org.commonmark.parser.Parser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MarkdownTextTest {
    private val readers = listOf(emptyList(), listOf(TablesExtension.create())).map { Parser.builder().extensions(it).build() }

    /** Text of paragraphs, line by line. Anything else than paragraphs, text and breaks fails. */
    private fun shown(markdown: String, reader: Parser): List<String> {
        val out = StringBuilder()
        fun look(node: Node) {
            when (node) {
                is Document, is Paragraph, is BlockQuote -> Unit
                is Text -> out.append(node.literal)
                is SoftLineBreak, is HardLineBreak -> out.append('\n')
                else -> throw AssertionError("${node.javaClass.simpleName} from:\n$markdown")
            }
            var child = node.firstChild
            while (child != null) {
                look(child)
                child = child.next
            }
            if (node is Paragraph) out.append('\n')
        }
        look(reader.parse(markdown))
        return out.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun assertLiteral(text: String) {
        val lines = text.split(Regex("\r\n|\r|\n")).map { it.trim() }.filter { it.isNotEmpty() }
        for (reader in readers) {
            assertEquals(text, lines, shown(MarkdownText.plain(text), reader))
            assertEquals("quoted $text", lines, shown(MarkdownText.quoted(MarkdownText.plain(text)), reader))
        }
    }

    @Test fun whatTheUserTypedIsShownAsTyped() {
        for (text in listOf(
            "- x", "+ x", "1. x", "2) x", "a\n===", "a\n---", "   - x", "\t- x", "    - x", "a\n    - x", "x\n   \n    code_a*b*", "# no", "> no", "***", "* * *", "- - -", "```\nx\n```", "~~~",
            "AT&amp;T &#65; R&D &copy;", "<script>x</script>", "<!-- x -->", "[x](javascript:alert(1))", "[x]: http://a", "![x](y)", "a | b\n:--- | ---", "a\n:---", "| a |\n| --- |", "a\\", "**b** _i_ `c` ~~s~~",
            "\u05e9\u05dc\u05d5\u05dd 123", "\u0645\u0631\u062d\u0628\u0627", "a\r\n- b\rc", "1234567890. x",
        )) assertLiteral(text)
    }

    @Test fun noMixOfSignsBecomesMarkdown() {
        val parts = listOf("-", "+", "=", "*", "_", "`", "~", "#", ">", "<", "[", "]", "(", ")", "!", "|", ":", "\\", "&", "&amp;", "1.", "2)", " ", "    ", "\t", "\n", "\n", "\n\n", "\r\n", "a", "b", "---", "<b>", "http://a.b", ";", "\"")
        val random = Random(5)
        repeat(30_000) { assertLiteral(buildString { repeat(random.nextInt(1, 14)) { append(parts.random(random)) } }) }
    }

    @Test fun codeShowsEveryBacktick() {
        val random = Random(6)
        repeat(5_000) {
            val text = buildString { repeat(random.nextInt(1, 9)) { append(listOf("`", "``", "a", "<b>", "\\", "~~~", "x y").random(random)) } }
            val span = readers[0].parse(MarkdownText.codeSpan(text)).firstChild.firstChild as Code
            assertEquals(text, span.literal)
            val block = readers[0].parse(MarkdownText.codeBlock(text, "text") + "\n\nend")
            assertEquals(text + "\n", (block.firstChild as FencedCodeBlock).literal)
            assertTrue(block.lastChild is Paragraph)
        }
    }

    @Test fun onlyWebAddressesBecomeLinks() {
        for (no in listOf("javascript:alert(1)", "file:///x", "ezer", "", " data:text/html,x", "https:x")) assertNull(MarkdownText.webAddress(no))
        for (yes in listOf("https://a.b/\\", "HTTPS://a.b/<x>", "http://a.b/x y)(", "https://a.b/?a=1&amp;b", " https://a.b/\n#x")) {
            val link = readers[0].parse("[t](${MarkdownText.webAddress(yes)})").firstChild.firstChild as Link
            val expected = yes.trim().replace("\\", "%5C").replace("<", "%3C").replace(">", "%3E").replace("\n", "%0A")
            assertEquals(expected, link.destination)
        }
    }

    @Test fun aFileLinkLeadsToTheFile() {
        for (name in listOf("a b.txt", "a(1)[2].txt", "100% #1.txt", "\u05d0.txt", "\ud83d\ude00.png", "a+b.txt")) {
            assertEquals("assets/$name", java.net.URLDecoder.decode(MarkdownText.assetPath(name), "UTF-8"))
        }
    }
}
