package com.shlok.ezer.core.engine.export.markdown

import com.shlok.ezer.core.export.AnswerOutcome
import com.shlok.ezer.core.engine.export.DirectoryExportSink
import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportAssetReader
import com.shlok.ezer.core.export.ExportBlock
import com.shlok.ezer.core.export.ExportDocument
import com.shlok.ezer.core.export.ExportIds
import com.shlok.ezer.core.export.ExportMeta
import com.shlok.ezer.core.export.ToolStep
import kotlinx.coroutines.runBlocking
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class MarkdownAnswerTest {
    /** What a reader shows that neither filters HTML nor checks links. */
    private fun shown(markdown: String): List<String> = listOf(emptyList(), listOf(TablesExtension.create())).map { extensions ->
        HtmlRenderer.builder().extensions(extensions).build().render(Parser.builder().extensions(extensions).build().parse(markdown))
    }

    private fun exported(vararg answers: String, steps: List<ToolStep> = emptyList()): String = runBlocking {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            val blocks = answers.mapIndexed { i, text -> ExportBlock.Answer(ExportIds.answer(i), text, AnswerOutcome.Succeeded, null, null, steps, emptyList()) }
            val reader = object : ExportAssetReader { override suspend fun open(asset: ExportAsset) = null }
            MarkdownExportBackend().render(ExportDocument(ExportMeta("c", "t", 1L, "test", "en"), blocks, emptyList()), reader, DirectoryExportSink(root)) {}
            File(root, "document.md").readText()
        } finally {
            root.deleteRecursively()
        }
    }

    private val live = Regex("""<(?:script|img src=x|svg|iframe)|(?:href|src)="[\s\p{Cc}]*(?:javascript|vbscript|data:text|file|intent|content)""", RegexOption.IGNORE_CASE)

    private fun assertDead(markdown: String, from: String = markdown) = shown(markdown).forEach { html ->
        assertFalse("from:\n$from\n\nexported:\n$markdown\n\nshown:\n$html", live.containsMatchIn(html))
    }

    @Test fun scriptNeverGetsOutOfWhatLooksLikeCode() {
        val x = "<script>x</script>"
        val answers = listOf(
            "`$x``", "\\`$x`", "- item\n\n  ```\n  code\n$x", "``$x`", "`a\n\n$x`", "> ```\n$x", "1. ```\n$x\n```", "    code\n$x", "text\n    $x", "~~~\na\n```\n$x\n~~~\n$x",
            "```a`b\n$x\n```", "| a | b |\n|---|---|\n| `$x | ` |", "<div>\n```\n</div>\n\n```\n$x\n```\n", "<!--\n```\n-->\n$x", "<SCRIPT\n>x</SCRIPT>", "\t$x\n\n$x", "- a\n\t- b\n\n\t\t```\n$x",
            "[a]: /u \"`\"\n$x `", "[a]($x)", "<https://a.b/`>$x`", "```\r$x\r```\r$x", "&#96;$x&#96;",
        )
        for (answer in answers) assertDead(exported(answer), answer)
    }

    @Test fun onlyHarmlessLinksStayLinks() {
        val addresses = listOf(
            "javascript:alert(1)", "JaVaScRiPt:alert(1)", "<javascript:alert(1)>", "< javascript:alert(1)>", "javascript&colon;alert(1)", "java&Tab;script:alert(1)", "&#106;avascript:alert(1)",
            "&#x6A;avascript&#58;alert(1)", "&#1;javascript:alert(1)", "javascript\\:alert(1)", "java&NewLine;script:alert(1)", "vbscript:x", "data:text/html,x", "DATA:text/html;base64,PHN2Zz4=",
            "file:///data/x", "intent:#Intent;end", "content://x/y",
        )
        for (address in addresses) {
            for (answer in listOf("[x]($address)", "![x]($address)", "[![x](https://a.b/c.png)]($address)", "a [x][1]\n\n[1]: $address", "[x]\n\n> [x]: $address", "- [x](  $address \"t\")", "\\\\[x]($address)", "!\\[a [x]($address)]")) {
                assertDead(exported(answer), answer)
            }
        }
        for (auto in listOf("<javascript:alert(1)>", "<JAVASCRIPT:alert(1)>", "<data:text/html,x>")) assertDead(exported(auto), auto)
        assertDead(exported("[x]: javascript:alert(1)", "see [x]"))
    }

    @Test fun harmlessAnswersStayAsTheyAre() {
        val kept = listOf(
            "`List<String>`", "a `List<\nString>` b", "> ```\n> a < b\n> ```", "text\n\n    if (a < b) {}", "```kotlin\nval a: List<String>\n```", "- x\n\n  ```\n  a < b\n  ```",
            "<https://a.b/c>", "<me@example.com>", "[x](https://a.b \"t\") ![y](http://a.b/c.png)", "[mail](mailto:a@b.c) [call](tel:+1) [up](../a.txt) [here](#there)", "[x][1]\n\n[1]: https://a.b",
            "![dot](data:image/png;base64,iVBORw0KGgo=)", "| a | b |\n|---|---|\n| `x<y` | 2 |", "# T\n\n* a\n* b\n\n**bold** _it_ 1 > 0 & [ ] todo",
        )
        for (answer in kept) assertEquals(answer, MarkdownAnswer.safe(answer))
        assertEquals("a &lt; b &lt;b>", MarkdownAnswer.safe("a < b <b>\n\n"))
        assertTrue(exported("[x](javascript:alert(1))").contains("\\[x](javascript:alert(1))"))
    }

    @Test fun anOpenFenceEndsWithItsAnswer() {
        for (answer in listOf("```kotlin\nval a = 1", "~~~~\nx\n~~~", "  ````\n```\n", "text\n\n```")) {
            val text = exported(answer, "second *answer*", steps = listOf(ToolStep(1, null, "t", null, null, false, 0, null)))
            for (html in shown(text)) {
                assertEquals(text, 2, Regex("<h2>Ezer</h2>").findAll(html).count())
                assertEquals(text, 2, Regex("<h3>Tool steps</h3>").findAll(html).count())
                assertTrue(text, "second <em>answer</em>" in html)
            }
        }
        assertEquals("```\na\n```", MarkdownAnswer.safe("```\na\n```"))
    }

    @Test fun aToolNameStaysACodeSpan() {
        val x = "<script>x</script>"
        for (tool in listOf("`$x", "$x`", "``$x`", "a\n\n$x", "a\r\n\r\n$x")) assertDead(exported("ok", steps = listOf(ToolStep(1, null, tool, null, null, false, 0, null))), tool)
        assertEquals("`` `a ``", MarkdownText.codeSpan("`a"))
        assertEquals("`a`", MarkdownText.codeSpan("a"))
    }

    @Test fun noMixOfSignsGetsThrough() {
        val parts = listOf("`", "`", "``", "```", "~~~", "\n", "\n", "\n\n", "  ", "    ", "\t", "> ", "- ", "1. ", "\\", "<script>", "</script>", "<script>x</script>", "<!--", "-->", "<div>", "[x]", "[", "]", "(", ")",
            "](javascript:a)", "[x]: javascript:a", "[x](javascript:a)", "<javascript:a>", "!", "|", "|---|---|\n", "| a | b |\n", "&lt;", "a", "<", ">", "\"", "https://a.b", "*", "#", "\r")
        val random = Random(9)
        repeat(20_000) {
            val answer = buildString { repeat(random.nextInt(1, 22)) { append(parts.random(random)) } }
            val safe = MarkdownAnswer.safe(answer)
            assertDead("## Ezer\n$safe\n\n### Tool steps\n", answer)
            assertTrue("$answer\n--\n$safe", shown("$safe\n\n### Tool steps\n").all { "<h3>Tool steps</h3>" in it })
        }
    }

    @Test fun longAnswersTakeNoLongTime() {
        for (part in listOf("`a ``b ", "<", "[x](javascript:a) ", "```\n<\n", "> ", "[", "a.", "- ")) {
            val answer = part.repeat(200_000 / part.length)
            val start = System.nanoTime()
            MarkdownAnswer.safe(answer)
            val took = (System.nanoTime() - start) / 1_000_000_000
            assertTrue("$part took $took s", took < 15)
        }
    }
}
