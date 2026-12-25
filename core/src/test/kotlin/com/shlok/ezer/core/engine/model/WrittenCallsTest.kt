package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class WrittenCallsTest {
    private val offered = setOf("tap", "back")
    private val call = """<tool_call>{"name":"tap","arguments":{"a":"x"}}</tool_call>"""
    private val bar = "\uFF5C"

    private fun scan(pieces: List<String>): Pair<String, List<Pair<String, String>>> {
        val text = StringBuilder()
        val calls = WrittenCalls(offered) { text.append(it) }.apply { pieces.forEach(::add); end() }.calls
        return text.toString() to calls.map { it.name to it.argsJson }
    }

    private fun scan(text: String) = scan(listOf(text))
    private fun untouched(text: String) = assertEquals(text to emptyList<Any>(), scan(text))

    @Test fun `every way to write a call is found`() {
        val one = listOf("tap" to """{"a":"x"}""")
        assertEquals("a   b" to one, scan("a $call b"))
        assertEquals("" to one, scan("""<|tool_call|>{"name":"tap","arguments":"{\"a\":\"x\"}"}</|tool_call|>"""))
        assertEquals("" to one, scan("""<||tool_call||> [{"name":"tap","arguments":{"a":"x"}}]</||tool_call||>"""))
        for (d in listOf("|DSML|", "||DSML||", "${bar}DSML$bar")) {
            assertEquals(d, "x  \n" to listOf("tap" to """{"a":" 1 ","n":3}"""),
                scan("x <${d}function_calls>\n<${d}invoke name=\"tap\">\n<${d}parameter name=\"a\" string=\"true\"> 1 </${d}parameter><${d}parameter name=\"n\" string=\"false\">3</${d}parameter>\n</${d}invoke></${d}function_calls>\n".replace("function_calls>\n<", "function_calls><")))
        }
    }

    @Test fun `7_18 a text about the marks stays, also one that never closes or holds no JSON`() {
        untouched("talk about <tool_call> tags")
        untouched("bad <tool_call>nope</tool_call> z")
        untouched("""open <tool_call>{"name":"tap"}""")
        untouched("""half <tool_call>{"name":"tap"</tool_call>""")
        untouched("end <tool_c")
        untouched("a < b <= c << d <div> </tool_call>")
        untouched("""bare <tool_call>{"name":"tap","arguments":{"a":oops}}</tool_call>""")
    }

    @Test fun `8_15 9_1_D a tool that is not offered never runs`() {
        untouched("""<tool_call>{"name":"pay","arguments":{}}</tool_call>""")
        untouched("""<tool_call>[{"name":"tap"},{"name":"pay"}]</tool_call>""")
        untouched("<|DSML|invoke name=\"pay\"></|DSML|invoke>")
    }

    @Test fun `8_15 9_1_D a call inside code never runs`() {
        untouched("```\n$call\n```")
        untouched("```json\n$call\n```\nafter")
        untouched("~~~~\n```\n$call\n~~~\n$call\n~~~~")
        untouched("so `$call` it is")
        untouched("so ``a ` $call`` it is")
        untouched("text\n\n    $call")
        untouched("text\n\t$call")
        untouched("text\n\n    see $call")
        untouched("```\nnever closed $call")
    }

    @Test fun `a call after code counts`() {
        assertEquals(1, scan("```\ncode\n```\n$call").second.size)
        assertEquals(1, scan("some `code` $call").second.size)
        assertEquals(1, scan("a lone ` here\n\n$call").second.size)
        assertEquals(1, scan("a lone ` here $call").second.size)
        assertEquals(1, scan("a `` lone ` $call\n\n``").second.size)
        assertEquals(0, scan("a lone ` here\n$call `").second.size)
        assertEquals(0, scan("open `` a < b and ` c $call `").second.size)
        assertEquals(2, scan("$call\n$call").second.size)
    }

    @Test fun `the pieces do not matter`() {
        val parts = listOf(call, "`", "``", "```", "~~~", "\n", "\n\n", "    ", " ", "<", "text", "</tool_call>", "<tool_call>", "<|tool_call|>", "{", "\u4e2d",
            "<|DSML|invoke name=\"back\">", "</|DSML|invoke>", "<|DSML|function_calls>", "</|DSML|function_calls>", "\r\n")
        val random = Random(7)
        repeat(3_000) {
            val text = (0..random.nextInt(12)).joinToString("") { parts[random.nextInt(parts.size)] }
            val pieces = ArrayList<String>()
            var at = 0
            while (at < text.length) { val to = minOf(text.length, at + 1 + random.nextInt(6)); pieces += text.substring(at, to); at = to }
            assertEquals(text, scan(text), scan(pieces))
        }
    }

    @Test fun `7_18 no half mark is ever shown`() {
        val seen = ArrayList<String>()
        WrittenCalls(offered) { seen += it }.apply { "hello $call".forEach { add(it.toString()) } }
        assertTrue(seen.joinToString("") == "hello  ")
    }

    @Test fun `nasty texts take linear time`() {
        val start = System.nanoTime()
        for (part in listOf("<tool_call>{", "<|DSML|invoke name=\"tap\">", "<|DSML|parameter name=\"a\">", "`<", "```\n", "<tool_call>{}</tool_call>", "~~~", "<"))
            scan(List(20_000) { part })
        scan("<|DSML|invoke name=\"tap\">" + "<|DSML|parameter name=\"a\">".repeat(30_000) + "</|DSML|invoke>")
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000)
    }

    @Test fun `many marks behind one backtick take linear time`() {
        val start = System.nanoTime()
        for (end in listOf("", "`")) scan(List(60_000) { if (it == 0) "`" else "<a " } + end)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 3_000)
    }

    @Test fun `in a reply the calls come after the real ones and never twice`() = with(Service.Chat) {
        val real = """"tool_calls":[{"id":"c1","function":{"name":"tap","arguments":"{\"a\": \"x\"}"}}]"""
        val text = "ok $call <tool_call>{\"name\":\"back\"}</tool_call>"
        answers(json("""{"choices":[{"message":{"content":${quoted(text)},$real},"finish_reason":"stop"}]}"""))
        val reply = ask()
        assertEquals(listOf("tap", "back"), reply.calls.map { it.name })
        assertEquals("c1", reply.calls[0].id)
        assertEquals("ok" to StopReason.ToolUse, reply.text to reply.stopReason)
    }

    @Test fun `9_2_18 marks in the thinking are removed, never run, and it keeps its private data`() = with(Service.Chat) {
        answers(json("""{"choices":[{"message":{"reasoning_content":${quoted("hm $call")},"content":"x"},"finish_reason":"stop"}]}"""))
        val reply = ask()
        assertEquals(emptyList<Any>(), reply.calls)
        val thought = reply.parts.filterIsInstance<Part.Thinking>().single()
        assertEquals("hm", thought.text)
        assertEquals("reasoning_content", ThoughtPlace.read(thought.opaque!!)!!.via)
    }

    @Test fun `without tools a written call is dropped and never run`() = with(Service.Chat) {
        answers(events(service.said("so $call")), events(service.said("so `$call`")))
        val reply = ask(tools = emptyList())
        assertEquals(listOf(Part.Text("so")), reply.parts)
        assertEquals(StopReason.EndTurn, reply.stopReason)
        assertEquals("so `$call`", ask(tools = emptyList()).text)
    }

    @Test fun `a call of an unknown tool stays in the text and is named, a quoted one is not`() {
        val made = "<tool_call>{\"name\": \"phone_dance\"}</tool_call>"
        with(Service.Chat) {
            answers(events(service.said("Let me try.\n$made")))
            assertEquals("Let me try.\n$made", ask().text)
        }
        assertEquals(listOf("phone_dance"), WrittenText.callsIn("Let me try.\n$made"))
        assertEquals(emptyList<String>(), WrittenText.callsIn("The page says `$made`."))
        assertEquals(emptyList<String>(), WrittenText.callsIn("Some models write <tool_call> before a call."))
    }

    @Test fun `code is cut out of an answer`() {
        assertFalse('x' in WrittenText.withoutCode("a `x` b"))
        assertFalse("tap" in WrittenText.withoutCode("says:\n```\n$call\n```\nand `$call`\n\n    see $call"))
        assertTrue("tap" in WrittenText.withoutCode("```\ncode\n```\n$call"))
        assertTrue("tap" in WrittenText.withoutCode("lone ` here\n\n$call"))
    }

    @Test fun `only this adapter reads calls from the text`() = everyService {
        if (service != Service.Chat) { answers(events(service.said(call))); assertEquals(call, ask().text) }
    }
}
