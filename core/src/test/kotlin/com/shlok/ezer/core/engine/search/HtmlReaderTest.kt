package com.shlok.ezer.core.engine.search

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlReaderTest {
    private fun read(html: String) = HtmlReader.read(Jsoup.parse(html, "https://a.example/dir/page"))
    private fun text(html: String) = read(html).text
    private val long = "Real text of the page. ".repeat(20).trim()

    @Test fun headingsListsTablesAndBreaksKeepTheirOrder() = assertEquals(
        "# Top\n\nOne two three\n\n- a\n\n- b\n\n- c\n\nx | y | z\n\nend\nlast",
        text("<h1>Top</h1><div>One <b>two <i>three</i></b><ul><li>a<ul><li>b</li></ul></li><li>c</li></ul></div>" +
            "<table><tr><td>x</td><td><span>y</span></td><td>z</td></tr></table>end<br>last"),
    )

    @Test fun codeStaysExactlyAsItWasButNotInsideATable() {
        assertEquals("Before\n\nif x:\n    run()\n\ty  z\n\nAfter", text("<p>Before</p><pre>if x:\n    run()\n\ty  z</pre><p>After</p>"))
        assertEquals("a\nb", text("<pre>a<br>b</pre>"))
        assertEquals("the first line keeps its indent", "  a\n b", text("<pre>  a\n b</pre>"))
        assertEquals("a | c\nd | b\nx | | y", text("<table><tr><td>a</td><td><p>c</p><p>d</p></td><td>b</td></tr><tr><td>x</td><td></td><td>y</td></tr></table>"))
        assertEquals("a | c | b", text("<table><tr><td>a</td><td><div><pre><code>c</code></pre></div></td><td>b</td></tr></table>"))
        assertEquals("a | x\ny | b", text("<table><tr><td>a</td><td><pre>x\n    y</pre></td><td>b</td></tr></table>"))
    }

    @Test fun spacesAndEmptyLinesAreJoined() = assertEquals("a b c\n\nd", text("<p> a \u00A0\t b\n c </p><p> </p><div></div><p>d</p>"))

    @Test fun whatTheReaderOfAPageDoesNotSeeIsLeftOut() {
        val hidden = listOf(
            "<nav>X</nav>", "<footer>X</footer>", "<aside>X</aside>", "<script>X</script>", "<style>X</style>", "<button>X</button>", "<textarea>X</textarea>",
            "<select><option>X</select>", "<svg><text>X</text></svg>", "<template>X</template>", "<div hidden>X</div>", "<div aria-hidden=true>X</div>",
            "<div role=banner>X</div>", "<div style='color:red; display: none'>X</div>", "<div style='VISIBILITY:hidden'><b>X</b></div>", "<!-- X -->",
        )
        for (part in hidden) assertEquals(part, "a\n\nb", text("<p>a</p>$part<p>b</p>"))
        assertEquals(emptyList<String>(), read("<p>a<nav><a href=/x>x</a></nav>").links)
    }

    @Test fun theMainTextWinsOverATeaserAndMenus() {
        assertEquals(long, text("<div>menu</div><article>$long</article>"))
        assertEquals(long, text("<div>menu</div><main>$long</main>"))
        assertTrue(text("<main><p>$long</p><article>Teaser</article></main>").startsWith("Real text"))
        assertTrue(text("<p>$long</p><article>Teaser</article>").startsWith("Real text"))
        assertTrue("two articles", text("<article>one</article><article>two</article>").contains("two"))
        assertEquals("an empty main is no page", "text", text("<main></main><p>text</p>"))
        assertEquals("a hidden main neither", "text", text("<div style='display:none'><main>trap</main></div><p>text</p>"))
    }

    @Test fun aPageInsideOneFormIsReadAndASearchBoxIsNot() {
        assertEquals(long, text("<form><div>$long</div></form>"))
        assertEquals(long, text("<form>Search here</form><p>$long</p>"))
    }

    @Test fun shortPagesAreGivenAndScriptShellsAreNot() {
        assertFalse(read("<p>Closed today. Opens Monday 9:00.</p><noscript><img src=pixel></noscript>").needsScripts)
        assertFalse(read("<p>Closed today.</p><script src=/a.js></script>").needsScripts)
        assertTrue(read("<p>Checking your browser.</p><script>${"x".repeat(100)}</script>").needsScripts)
        assertTrue(read("<p>Loading</p><noscript>Enable JavaScript</noscript>").needsScripts)
        assertTrue(read("<div id=app></div>").needsScripts)
        assertFalse(read("<p>$long</p><noscript>Enable JavaScript</noscript>").needsScripts)
    }

    @Test fun linksAreWholeAddressesOnceAndNoMoreThanFifty() {
        assertEquals(
            listOf("https://a.example/dir/b", "https://c.example/", "http://d.example/"),
            read("<a href=b>1</a><a href=b>2</a><a href=//c.example>3</a><a href=http://d.example/>4</a><a href=mailto:x@y.z>5</a><a href=javascript:x>6</a><a href=#top>7</a><a>8</a>").links,
        )
        assertEquals(50, read(List(60) { "<a href=/$it>x</a>" }.joinToString("")).links.size)
        assertEquals(listOf("https://base.example/b"), read("<head><base href=https://base.example/></head><a href=b>x</a>").links)
    }

    @Test(timeout = 60_000) fun noNestingIsTooDeep() {
        for (depth in listOf(3_000, 10_000, 200_000)) for (tag in listOf("div", "b", "ul><li", "span")) {
            assertTrue("$tag $depth", text("<p>first</p>" + "<$tag>".repeat(depth) + "The end").replace("- ", "").endsWith("The end"))
        }
    }

    @Test fun oddPagesDoNotBreakIt() {
        listOf("", "x", "<frameset><frame src=a></frameset>", "<table><table><td>", "</p></div>", "<li>", "<td>a", "<h1>", "<pre>", "\u0000").forEach(::read)
        assertEquals("x", text("x"))
    }
}
