package com.shlok.ezer.core.search

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlReaderTest {
    private fun text(html: String) = HtmlReader.read(Jsoup.parse(html)).text

    @Test fun preformattedTextInsideACellKeepsTheRowOnOneLine() {
        assertEquals("a | c | b", text("<table><tr><td>a</td><td><pre><code>c</code></pre></td><td>b</td></tr></table>"))
    }

    @Test fun multilinePreformattedTextInACellKeepsTheSeparatorsWithTheirCells() {
        assertEquals("a | x\ny | b", text("<table><tr><td>a</td><td><pre>x\n    y</pre></td><td>b</td></tr></table>"))
    }

    
    @Test fun preformattedTextNestedInACellReadsLikeTheSameCellWithoutPre() {
        fun row(cell: String) = text("<table><tr><td>a</td><td>$cell</td><td>b</td></tr></table>")
        assertEquals(row("<div>c</div>"), row("<div><pre><code>c</code></pre></div>"))
    }

    @Test fun preformattedTextOutsideTablesStaysItsOwnBlock() {
        assertEquals("Before\n\nif x:\n    run()\n\nAfter", text("<p>Before</p><pre>if x:\n    run()</pre><p>After</p>"))
    }

    @Test fun nestedHeadingsListsAndCellsKeepTheirOrder() {
        assertEquals(
            "# Top\n\nOne two three\n\n- a\n\n- b\n\n- c\n\nx | y | z\n\nend",
            text("<h1>Top</h1><div>One <b>two <i>three</i></b><ul><li>a<ul><li>b</li></ul></li><li>c</li></ul></div>" +
                "<table><tr><td>x</td><td><span>y</span></td><td>z</td></tr></table>end"),
        )
    }

    /** Every fetch must end, whatever is nested in the page. */
    @Test fun deeplyNestedPagesAreReadOrRefused() = runBlocking {
        MockWebServer().use { server ->
            for (tag in listOf("div", "b", "a href=x", "span", "ul><li", "table><tr><td", "p", "font", "svg", "form", "pre", "h1", "template", "article")) {
                val open = "<$tag>"
                val body = open.repeat(minOf(200_000, 3_000_000 / open.length)) + "The end of it. " + "Long text. ".repeat(30)
                server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody(body))
                val result = withTimeout(60_000) { DirectFetch(OkHttpClient()).fetch(server.url("/").toString()) }
                if (tag == "div" || tag == "b" || tag == "ul><li") assertTrue((result as WebFetchResult.Success).page.text.contains("The end of it."))
            }
        }
    }

    @Test fun aPageThatTakesTooLongToParseIsGivenUp() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<button>".repeat(200_000)))
            val result = withTimeout(8_000) { DirectFetch(OkHttpClient(), timeoutSec = 2).fetch(server.url("/").toString()) }
            assertEquals("unreachable", (result as WebFetchResult.Failure).code)
        }
    }
}
