package com.shlok.ezer.core.engine.knowledge.oldtests

import com.shlok.ezer.core.engine.knowledge.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrontMatterTest {
    @Test fun parsesListsAndQuotes() {
        val (m, body) = FrontMatter.parse("---\nname: whatsapp\nupdated: \"2026-10-08\"\naliases: [WhatsApp, 'we, chat', \"x\"]\n---\nBody\nSecond line\n")
        assertEquals("whatsapp", m["name"])
        assertEquals("2026-10-08", m["updated"])
        assertEquals(listOf("WhatsApp", "we, chat", "x"), m["aliases"])
        assertEquals("Body\nSecond line", body)
    }

    @Test fun noFrontMatterIsAllBody() {
        val (m, body) = FrontMatter.parse("Body only")
        assertEquals(emptyMap<String, Any>(), m); assertEquals("Body only", body)
    }

    @Test fun handlesBomCrLfCommentsAndQuotedCommas() {
        val (m, body) = FrontMatter.parse("\ufeff---\r\nname: demo\r\n# comment: not in the header\r\naliases: [\"a, b\", 'c']\r\n---\r\nBody\r\n")
        assertEquals("demo", m["name"])
        assertEquals(listOf("a, b", "c"), m["aliases"])
        assertEquals("Body", body)
    }

    @Test fun quotesAreOnlyStrippedWhenTheyWrapTheWholeValue() {
        val (m, _) = FrontMatter.parse("---\nname: 'demo'\nnote: before\"quote\"after\n---\nBody")
        assertEquals("demo", m["name"])
        assertEquals("before\"quote\"after", m["note"])
    }

    @Test fun apostropheInsideAListItemDoesNotSwallowTheNextComma() {
        val (m, _) = FrontMatter.parse("---\naliases: [McDonald's, Mickey D's, \"Joe's, Inc\", 'a, b']\n---\nBody")
        assertEquals(listOf("McDonald's", "Mickey D's", "Joe's, Inc", "a, b"), m["aliases"])
    }

    @Test fun unterminatedHeaderIsAllBodyAndBlankKeysAreSkipped() {
        val (m, body) = FrontMatter.parse("---\nname: demo\nBody without an end marker")
        assertEquals(emptyMap<String, Any>(), m)
        assertTrue(body.startsWith("---"))
        val (m2, _) = FrontMatter.parse("---\n: empty key\nname: demo\n---\nBody")
        assertEquals("demo", m2["name"])
        assertEquals(1, m2.size)
    }
}
