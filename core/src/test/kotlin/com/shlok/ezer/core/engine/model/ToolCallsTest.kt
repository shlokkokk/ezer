package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallsTest {
    private fun pieces(vararg calls: String, finish: String = "tool_calls") =
        events(calls.map { """{"choices":[{"delta":{"tool_calls":[$it]}}]}""" } + """{"choices":[{"delta":{},"finish_reason":"$finish"}]}""" + "[DONE]")

    private fun piece(arguments: String, index: Int? = null, id: String? = null, name: String? = null) =
        "{" + listOfNotNull(index?.let { "\"index\":$it" }, id?.let { "\"id\":\"$it\"" },
            "\"function\":{" + listOfNotNull(name?.let { "\"name\":\"$it\"" }, "\"arguments\":${quoted(arguments)}").joinToString(",") + "}").joinToString(",") + "}"

    @Test fun `7_9 all six ways to send pieces give the same two calls`() = with(Service.Chat) {
        val forms = mapOf(
            "numbered" to listOf(piece("{\"a\":", 0, "c1", "tap"), piece("\"x\"}", 0), piece("{}", 1, "c2", "back")),
            "mixed" to listOf(piece("{\"a\":", 0, "c1", "tap"), piece("{", 1, "c2", "back"), piece("\"x\"}", 0), piece("}", 1)),
            "no number" to listOf(piece("{\"a\":", null, "c1", "tap"), piece("\"x\"}"), piece("{", null, "c2", "back"), piece("}")),
            "always zero" to listOf(piece("{\"a\":", 0, "c1", "tap"), piece("\"x\"}", 0), piece("{", 0, "c2", "back"), piece("}", 0)),
            "new ids" to listOf(piece("{\"a\":", 0, "c1", "tap"), piece("\"x\"}", 0, "c9"), piece("{", 1, "c2", "back"), piece("}", 1, "c8")),
            "all repeated" to listOf(piece("{\"a\":", 0, "c1", "tap"), piece("\"x\"}", 0, "c1", "tap"), piece("{", 1, "c2", "back"), piece("}", 1, "c2", "back")),
        )
        for ((name, form) in forms) {
            answers(pieces(*form.toTypedArray()))
            assertEquals(name, listOf(Part.ToolCall("c1", "tap", "{\"a\":\"x\"}"), Part.ToolCall("c2", "back", "{}")), ask().calls)
        }
    }

    @Test fun `7_10 a call without id or name is a bad stream, empty arguments are an empty object`() = with(Service.Chat) {
        answers(pieces(piece("{}", 0, null, "tap")), pieces(piece("{}", 0, "c1")), pieces(piece("", 0, "c1", "tap")))
        repeat(2) { assertTrue((fails() as ModelError.BadResponse).inStream) }
        assertEquals("{}", ask().calls.single().argsJson)
    }

    @Test fun `7_11 broken arguments are given on as they are and go back as an empty object`() = with(Service.Chat) {
        answers(pieces(piece("{\"a\": x", 0, "c1", "tap")), json(service.whole("ok")))
        val call = ask().calls.single()
        assertEquals("{\"a\": x", call.argsJson)
        server.takeRequest()
        ask(listOf(user(text("hi")), ai(call)), stream = false)
        assertEquals("{}", body().objects("messages").last().objects("tool_calls")[0].obj("function")!!["arguments"].toString().trim('"'))
    }

    @Test fun `7_12 8_6 9_2_1 a cut call ends as MaxTokens at every service`() {
        val half = "{\\\"a\\\":\\\"hal"
        val cut = mapOf(
            Service.Chat to pieces(piece("{\"a\":\"hal", 0, "c", "tap"), finish = "length"),
            Service.Anthropic to events("""{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"c","name":"tap","input":{}}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"$half"}}""", """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""", """{"type":"message_stop"}"""),
            Service.Gemini to events("""{"candidates":[{"content":{"parts":[{"functionCall":{"name":"tap","args":{"a":"hal"}}}]},"finishReason":"MAX_TOKENS"}]}"""),
            Service.Responses to events("""{"type":"response.output_item.done","item":{"type":"function_call","call_id":"c","name":"tap","arguments":"$half","status":"incomplete"}}""",
                """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}"""),
        )
        for ((service, answer) in cut) with(service) {
            answers(answer)
            assertEquals(StopReason.MaxTokens, ask().stopReason)
        }
    }

    @Test fun `a cut item at Responses counts as cut whatever the reply says`() = with(Service.Responses) {
        answers(events("""{"type":"response.output_item.done","item":{"type":"function_call","call_id":"c","name":"tap","arguments":"{","status":"incomplete"}}""", """{"type":"response.completed","response":{}}"""))
        assertEquals(StopReason.MaxTokens, ask().stopReason)
    }

    @Test fun `8_1 a stream that breaks after a whole call gives no call`() {
        val whole = mapOf(
            Service.Chat to """{"choices":[{"delta":{"tool_calls":[${piece("{}", 0, "c", "tap")}]}}]}""",
            Service.Gemini to """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"tap","args":{}}}]}}]}""",
            Service.Responses to """{"type":"response.output_item.done","item":{"type":"function_call","call_id":"c","name":"tap","arguments":"{}"}}""",
            Service.Anthropic to """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"c","name":"tap","input":{}}}""",
        )
        for ((service, event) in whole) with(service) {
            answers(events(event))
            assertTrue(fails() is ModelError.StreamCut)
        }
    }

    @Test fun `7_14 a service that loses calls is asked as a stream from then on`() = with(Service.Chat) {
        answers(json("""{"choices":[{"message":{"content":""},"finish_reason":"tool_calls"}]}"""), pieces(piece("{}", 0, "c", "tap")), events(service.said("x")))
        assertEquals("tap", ask(stream = false).calls.single().name)
        ask(stream = false)
        assertEquals(listOf("false", "true", "true"), List(3) { body()["stream"].toString() })
    }

    @Test fun `7_17 an Anthropic call without arguments is an empty object`() = with(Service.Anthropic) {
        answers(events("""{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"c","name":"back","input":{}}}""", """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""", """{"type":"message_stop"}"""))
        assertEquals("{}", ask().calls.single().argsJson)
    }

    @Test fun `9_2_15 arguments may come as an object`() = with(Service.Chat) {
        answers(json("""{"choices":[{"message":{"tool_calls":[{"id":"c","function":{"name":"tap","arguments":{"a":"x"}}}]},"finish_reason":"tool_calls"}]}"""))
        assertEquals("{\"a\":\"x\"}", ask(stream = false).calls.single().argsJson)
    }

    @Test fun `9_2_11 no id comes twice in a conversation`() {
        val leaked = Service.Chat.said("<tool_call>{\"name\":\"tap\"}</tool_call>")
        val nameless = listOf("""{"candidates":[{"content":{"parts":[{"functionCall":{"name":"tap"}},{"functionCall":{"name":"tap"}}]},"finishReason":"STOP"}]}""")
        for ((service, reply) in listOf(Service.Chat to leaked, Service.Gemini to nameless)) with(service) {
            val history = hello.toMutableList()
            repeat(3) {
                answers(events(reply))
                val calls = ask(history).calls
                history += listOf(ai(*calls.toTypedArray()), results(*calls.map { Part.ToolResult(it.id, "r", false) }.toTypedArray()))
            }
            val ids = history.flatMap { it.calls() }.map { it.id }
            assertEquals(ids.size, ids.toSet().size)
            assertTrue(ids.all { it.length <= 64 && it.matches(Regex("[a-zA-Z0-9_-]+")) })
        }
    }

    @Test fun `9_2_11 an id that the service uses again gets a new end`() = with(Service.Chat) {
        answers(pieces(piece("{}", 0, "call_0", "tap")))
        val id = ask(listOf(user(text("x")), ai(Part.ToolCall("call_0", "tap", "{}")), results(Part.ToolResult("call_0", "r", false)))).calls.single().id
        assertTrue(id != "call_0" && id.startsWith("call_0-"))
    }
}
