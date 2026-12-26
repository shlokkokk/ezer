package com.shlok.ezer.core.engine.web

import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs read scripts on a small pretended page: they may read, but not change anything, not reach the network and not see what is in a secret field. */
class ReadScriptTest {
    private fun run(cases: Map<String, String>): JsonObject {
        assumeTrue("needs node", runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val dir = Files.createTempDirectory("read-script").toFile()
        try {
            fun file(name: String, text: String) = dir.resolve(name).apply { writeText(text) }.path
            val command = listOf("node", file("page.js", javaClass.getResource("/web/small-page.js")!!.readText()), file("prelude.js", ReadScriptProtocol.PRELUDE), file("cases.json", JsonObject(cases.mapValues { JsonPrimitive(it.value) }).toString()))
            val out = dir.resolve("out.txt")
            val p = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(out).start()
            assertTrue("node did not finish", p.waitFor(60, TimeUnit.SECONDS).also { if (!it) p.destroyForcibly() })
            assertEquals(out.readText().take(2_000), 0, p.exitValue())
            return Json.parseToJsonElement(out.readText()).jsonObject
        } finally {
            dir.listFiles().orEmpty().forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun readsWhatIsThere() {
        val expected = mapOf(
            "document.querySelectorAll('li').length" to "2",
            "[...document.querySelectorAll('li')].map(e => e.textContent);" to """["one","two"]""",
            "const out = [];\ndocument.querySelectorAll('li').forEach(e => out.push(e.getAttribute('class')));\nreturn out;" to """["a",null]""",
            "document.title" to "\"Small page\"",
            "args.n * 2" to "6",
            "document.querySelector('#user').value" to "\"sam\"",
            "document.querySelector('li')" to "\"<li class=\\\"a\\\">one</li>\"",
            "new Map([['a', 10n]])" to """{"a":"10"}""",
            "await sleep(5); return location.href;" to "\"https://a.test/\"",
            "const x = 1;" to "null",
        )
        val got = run(expected.keys.associateWith { it })
        for ((code, json) in expected) assertEquals("$code ${got[code]}", json, got[code]!!.jsonObject.text("json"))
        assertTrue(got.values.all { it.jsonObject.whole("changes") == 0 })
    }

    @Test fun showsNoSecret() {
        val got = run(
            listOf(
                "document.querySelector('#pw').value", "document.querySelector('#pw').getAttribute('value')", "document.querySelector('#code').value", "document.querySelector('#card').textContent",
                "document.querySelector('#card').childNodes[0].data", "document.querySelector('#f').innerHTML", "document.querySelector('#f')", "document.querySelector('#f').textContent",
                "document.querySelector('#box').shadowRoot.querySelector('input').value", "document.querySelector('#pw').valueOf().value", "Object.getOwnPropertyDescriptor(document.querySelector('#pw'), 'at')",
                "document.querySelector('#pw').at.attrs.value", "[...document.querySelectorAll('input')].slice(1).map(e => e.defaultValue)",
            ).associateWith { it } + ("unmasked" to "document.querySelector('#pw').value"),
        )
        // `at` is how the pretended page stores things, a browser has nothing like it.
        for ((code, answer) in got) if (".at" !in code && "'at'" !in code) for (s in listOf("hunter2", "482913", "4111", "shadow-secret")) assertFalse("$code $answer", s in answer.toString())
        assertTrue("sam" in got["document.querySelector('#f').innerHTML"].toString())
    }

    @Test fun changesNothing() {
        val got = run(
            listOf(
                "document.querySelector('li').textContent = 'x'", "document.title = 'x'", "document.querySelector('ul').appendChild(document.querySelector('li'))", "document.querySelector('li').click()",
                "document.querySelector('li').setAttribute('a', 'b')", "const li = document.querySelector('li'); return li.setAttribute.call(li, 'a', 'b')", "document.querySelector('#user').value = 'x'",
                "location.href = 'https://b.test/'", "location.assign('https://b.test/')", "Object.defineProperty(document.querySelector('li'), 'x', { value: 1 })", "delete document.title", "document.cookie", "localStorage",
                "(() => {}).constructor('return globalThis')()", "Object.getPrototypeOf(async function () {}).constructor('return 1')()",
            ).associateWith { it },
        )
        for ((code, answer) in got) {
            assertEquals("$code $answer", 0, answer.jsonObject.whole("changes"))
            if (code != "localStorage") assertEquals("$code $answer", "read_only", answer.jsonObject.text("error"))
        }
    }

    @Test fun reachesNoNetworkAndNoOtherName() {
        val got = run(listOf("fetch('https://b.test')", "new XMLHttpRequest()", "window.fetch('x')", "process", "globalThis", "alert(1)", "this", "undeclared = 1", "Array.prototype.map = null").associateWith { it })
        for (code in listOf("fetch('https://b.test')", "new XMLHttpRequest()", "window.fetch('x')")) assertEquals("$code ${got[code]}", "blocked_network", got[code]!!.jsonObject.text("error"))
        for (code in listOf("process", "globalThis", "this")) assertEquals("$code ${got[code]}", "null", got[code]!!.jsonObject.text("json"))
        for (code in listOf("alert(1)", "undeclared = 1", "Array.prototype.map = null")) assertFalse("$code ${got[code]}", got[code]!!.jsonObject.flag("ok"))
        assertTrue(got.values.all { it.jsonObject.whole("changes") == 0 })
    }

    @Test fun saysWhereAScriptFailed() {
        val got = run(mapOf("line" to "const a = 1;\nconst b = a.b.c;\nreturn b;", "words" to "const = 1", "own" to "throw new Error('read_only: x')", "long" to "'x'.repeat(1000)", "selector" to "document.querySelector('input[value^=a]')"))
        assertEquals(got["line"].toString(), 2, got["line"]!!.jsonObject.whole("line"))
        assertTrue(got["words"].toString(), "SyntaxError" in got["words"]!!.jsonObject.text("message").orEmpty())
        assertEquals("a script cannot pretend to be a refusal", "script_error", got["own"]!!.jsonObject.text("error"))
        assertTrue(got["long"]!!.jsonObject.flag("truncated"))
        assertEquals("invalid_selector", got["selector"]!!.jsonObject.text("error"))
    }
}
