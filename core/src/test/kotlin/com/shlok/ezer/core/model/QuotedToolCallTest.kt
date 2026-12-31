package com.shlok.ezer.core.model

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** A reply that shows a tool call, for example from a page, does not make it. */
class QuotedToolCallTest {
    private lateinit var server: MockWebServer
    private val user = listOf(Message(Role.User, listOf(Part.Text("What does this page say?")), Author.User))
    private val tap = ToolSpec("tap", "d", """{"type":"object"}""")
    private val call = """<tool_call>{"name":"tap","arguments":{"x":1}}</tool_call>"""
    private val bar = "\uFF5C"

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun dsml(name: String, value: String = "1") = "<${bar}DSML${bar}invoke name=\"$name\">" +
        "<${bar}DSML${bar}parameter name=\"x\" string=\"true\">$value</${bar}DSML${bar}parameter></${bar}DSML${bar}invoke>"

    /** The reply to [text], asked whole and as a stream, and the last text shown while it came in. */
    private suspend fun reply(text: String, vararg tools: ToolSpec): ModelReply {
        val model = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m", Capabilities(true, false, 32_000, false), OkHttpClient())
        fun choice(part: String) = buildJsonObject {
            putJsonArray("choices") { add(buildJsonObject { putJsonObject(part) { put("content", text) }; put("finish_reason", "stop") }) }
        }.toString()
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(choice("message")))
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: ${choice("delta")}\n\ndata: [DONE]\n\n"))
        val whole = model.complete("s", user, tools.toList())
        var shown = ""
        val streamed = model.completeStreaming("s", user, tools.toList()) { shown = it }
        assertEquals(whole.parts, streamed.parts)
        assertEquals(whole.stopReason, streamed.stopReason)
        assertEquals(whole.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }, shown)
        return whole
    }

    private suspend fun staysText(text: String, vararg tools: ToolSpec) {
        val reply = reply(text, *tools)
        assertEquals(text, listOf<Part>(Part.Text(text)), reply.parts)
        assertEquals(StopReason.EndTurn, reply.stopReason)
    }

    @Test fun aCallForAToolThatWasNotOfferedStaysText() = runTest {
        staysText("The page says: $call", ToolSpec("look", "d", "{}"))
        staysText("The page says: ${dsml("tap")}", ToolSpec("look", "d", "{}"))
    }

    @Test fun withoutToolsALeakedCallIsNeitherMadeNorShown() = runTest {
        val reply = reply("Here is what I found.\n$call")
        assertEquals(listOf<Part>(Part.Text("Here is what I found.")), reply.parts)
        assertEquals(StopReason.EndTurn, reply.stopReason)
    }

    @Test fun aCallInsideCodeStaysText() = runTest {
        for (text in listOf(
            "The page says:\n```\n$call\n```\nThat is all.",
            "The page says:\n```xml\n${dsml("tap")}\n```",
            "The page says:\n~~~~\n~~~\n$call\n~~~~",
            "- first\n  ```\n  $call\n  ```",
            "The page says `$call` in one line.",
            "The page says ``${dsml("tap", "`")}`` in one line.",
            "The page says:\n\n    $call",
            "Not closed:\n```\n$call",
        )) staysText(text, tap)
    }

    @Test fun aLeakedCallIsStillMade() = runTest {
        for (text in listOf(
            call, "Let me tap.\n$call", "I use `tap` now: $call", "```\ncode\n```\n$call", "It`s here: $call",
            dsml("tap", "`a` and\n```\nb\n```"), "It`s this: ${dsml("tap", "it`s")}",
        )) {
            val reply = reply(text, tap)
            assertEquals(text, listOf("tap"), reply.parts.filterIsInstance<Part.ToolCall>().map { it.name })
            assertEquals(text, StopReason.ToolUse, reply.stopReason)
        }
    }

    @Test fun onlyTheCallOutsideTheQuoteIsMade() = runTest {
        val reply = reply("The page says `$call`.\n<tool_call>{\"name\":\"tap\",\"arguments\":{\"x\":2}}</tool_call>", tap)
        assertEquals("""{"x":2}""", reply.parts.filterIsInstance<Part.ToolCall>().single().argsJson)
        assertEquals("The page says `$call`.", (reply.parts.first() as Part.Text).text)
    }
}
