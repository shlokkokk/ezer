package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.assembly.knownToolNames
import com.shlok.ezer.core.assembly.knownTools
import com.shlok.ezer.core.assembly.legacyNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormerNamesOldNewTest {
    private val old = legacyNames()
    private val new = FormerNames(knownToolNames())
    private val asked = old.names + new.names + knownToolNames() + listOf("finish", "phone_ask_app_ai", "nothing", "", "phone_", "browser_tap", "phone_run_old")

    @Test fun `every old name leads to the same tools`() {
        assertEquals((old.names - new.names) to (new.names - old.names), emptySet<String>() to emptySet<String>())
        for (name in asked) {
            assertEquals(name, old.replacements(name), new.replacements(name))
            assertEquals(name, old.resolve(name), new.resolve(name))
            assertEquals(name, old.resolve(name) { it.startsWith("web_") }, new.resolve(name) { it.startsWith("web_") })
            assertEquals(name, old.retiredAs(name) == null, new.retiredAs(name) == null)
        }
    }

    @Test fun `the arguments pick the same one of two`() {
        val given = listOf("{}", """{"kind":"app"}""", """{"kind":"site"}""", """{"kind":"skill"}""", """{"kind":"personal"}""", """{"kind":"other"}""", """{"name":"app:com.x"}""",
            """{"name":"skill:a"}""", """{"name":"plain"}""", """{"name":5}""").map { Json.parseToJsonElement(it).jsonObject }
        for (name in asked) for (args in given) assertEquals("$name $args", old.replacements(name, args), new.replacements(name, args))
    }

    @Test fun `texts are brought up to date in the same way`() {
        val texts = asked.filter { it.isNotEmpty() && old.retiredAs(it) == null }.flatMap { listOf("Use `$it` now.", "Use $it now.", "a/$it, x.$it and ($it)") } +
            listOf("Tap the button, then scroll.", "", "`tap` and tap, browser_tap or `browser_read_page`.", "my_own_word stays")
        for (t in texts) assertEquals(old.rewrite(t), new.rewrite(t))
    }

    @Test fun `no present name is read as an old one`() = knownToolNames().forEach { assertEquals(emptyList<String>(), new.replacements(it)) }

    @Test fun `every tool says what it leaves behind`() {
        val here = knownTools().names
        assertEquals(emptyList<String>(), here.filter { KnownLeaves.of(it) == Leaves.Undeclared })
        assertTrue((KnownLeaves.names - knownToolNames()).toString(), knownToolNames().containsAll(KnownLeaves.names))
    }
}
