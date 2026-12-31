package com.shlok.ezer.core.engine.web

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs page scripts: they act through `ezer` and reach nothing else. And asks the reader what it says about a page. */
class PageScriptTest {
    private fun run(vararg code: String) = InNode.run("script-driver.js", PageScriptProtocol.PRELUDE, code.associateWith { JsonPrimitive(it) })
    private fun JsonObject.of(code: String) = getValue(code).jsonObject

    @Test fun callsGoOutAndAnswersComeBack() {
        val expected = mapOf(
            "return await ezer.tap('e1')" to """{"op":"tap","args":{"ref":"e1"}}""",
            "return await ezer.type('e1', 42, {enter: true})" to """{"op":"type","args":{"ref":"e1","text":"42","enter":true}}""",
            "return await ezer.text()" to """{"op":"text","args":{"selector":"body"}}""",
            "return await ezer.wait({text: 'Done', timeoutMs: 5})" to """{"op":"waitText","args":{"text":"Done","timeoutMs":5}}""",
            "return (await Promise.all([ezer.snapshot(), ezer.scroll('down')])).map(x => x.op)" to """["snapshot","scroll"]""",
            "try { await ezer.tap('gone') } catch (e) { return e.message }" to "\"stale_ref: look again\"",
            "return await ezer.wait(1)" to "true",
            "const x = 1" to "null",
            "return new Map([['a', new Set([1n])]])" to """{"a":["1"]}""",
        )
        val got = run(*expected.keys.toTypedArray())
        for ((code, json) in expected) assertEquals("$code ${got[code]}", Json.parseToJsonElement(json), got.of(code).text("json")?.let(Json::parseToJsonElement))
        val said = "console.log('a', {b: 1}); ezer.log(2)"
        assertEquals("""["a {\"b\":1}","2"]""", run(said).of(said)["logs"].toString())
    }

    @Test fun nothingElseIsInReach() {
        val nothing = listOf("document", "window", "globalThis", "self", "fetch", "XMLHttpRequest", "location", "localStorage", "open", "importScripts", "process", "require", "touch", "__ezerTake", "__ezerSettle")
        val shut = listOf(
            "return eval('1')", "return Function('return 1')()", "return (() => {}).constructor('return document')()", "return (async () => {}).constructor('return document')()",
            "return (function* () {}).constructor('return document')()", "return [].map.constructor('return fetch')()", "return ezer.tap.constructor('return fetch')()",
            "return fetch('https://a.test')", "return document.title", "return new XMLHttpRequest()", "Array.prototype.map = 1", "ezer.tap = 1", "JSON.stringify = 1", "x = 1",
            "return } }; fetch('x'); { {",
        )
        val got = run(*nothing.map { "return typeof $it" }.toTypedArray(), *shut.toTypedArray(), "return typeof this")
        for (n in nothing + "this") assertEquals(n, "\"undefined\"", got.of("return typeof $n").text("json"))
        for (code in shut) assertTrue("$code ${got[code]}", got.of(code).text("failed") != null)
        for ((code, r) in got) assertTrue("$code $r", r.jsonObject.list("touched").isEmpty() && r.jsonObject.list("calls").isEmpty())
    }

    @Test fun anErrorNamesTheLineOfTheScript() {
        val code = "const a = 1;\nconst b = 2;\nnull.x;"
        val stack = run(code).of(code).text("failed")!!
        // Node leaves out the two lines that a browser puts in front of a function from text.
        val line = Regex(PageScriptProtocol.SOURCE_URL + ":(\\d+)").find(stack)!!.groupValues[1].toInt()
        assertTrue("$stack", line - PageScriptProtocol.LINE_OFFSET in 1..3)
    }

    private fun ask(mode: String, selector: String, vararg fields: String) = buildJsonObject {
        put("mode", mode); put("selector", selector); put("fields", kotlinx.serialization.json.JsonArray(fields.map(::JsonPrimitive))); put("limit", 10); put("maxChars", 100)
    }

    @Test fun theReaderKeepsSecretsToItself() {
        val asks: Map<String, JsonElement> = mapOf(
            "count" to ask("count", "li"), "has" to ask("has", "table"), "text" to ask("text", "li"), "user" to ask("one", "#user", "value", "attrs"),
            "pw" to ask("one", "#pw", "value", "attrs", "text"), "card" to ask("one", "#card", "value", "text"), "form" to ask("one", "#f", "text"),
            "inputs" to ask("all", "input", "value"),
        )
        val got = InNode.run("small-page.js", PageScriptProtocol.READER, asks)
        fun value(name: String) = got.of(name).also { assertTrue("$name $it", it.flag("ok")) }["value"]
        assertEquals("2", value("count").toString())
        assertEquals("false", value("has").toString())
        assertEquals("\"one\\ntwo\"", value("text").toString())
        assertEquals("sam", (value("user") as JsonObject).text("value"))
        assertEquals("***", (value("pw") as JsonObject).text("value"))
        for (secret in listOf("hunter2", "482913", "4111")) assertTrue(secret, secret !in got.toString())
    }
}
