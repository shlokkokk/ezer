package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolBookTest {
    private class T(
        override val name: String, override val capability: String? = null, override val door: Door = Door.Inside, override val risk: Risk = Risk.Read,
        override val verb: Verb = Verb.Wait, override val withScreens: Boolean = false, override val yields: Boolean = false,
        override val sheet: ToolSheet = ToolSheet("all about $name", mapOf("text" to JsonObject(emptyMap()), "code" to JsonObject(emptyMap())), brief = "short $name"),
        private val body: suspend (JsonObject) -> ToolExecution = { ToolExecution(OK) },
    ) : EngineTool {
        override var available = true
        override var offered = true
        val ran = mutableListOf<JsonObject>()
        override fun reads(args: JsonObject) = risk == Risk.Read && "text" !in args
        override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution { ran += args.fields; return body(args.fields) }
    }

    private val problems = mutableListOf<String>()
    private fun shelf(id: String, vararg tools: T, screens: Boolean = false, folds: Boolean = true) = ToolShelf(id, folds, screens) { tools.toList() }
    private fun usual() = ToolBook(
        listOf(T("wait"), T("hand_to_user", withScreens = true), T("web_search")),
        listOf(shelf("phone", T("phone_open", "phone", Door.Opens), T("phone_tap", "phone"), screens = true),
            shelf("web", T("web_open", "web", Door.Opens), T("web_tap", "web"), T("web_look", "web", Door.Alone), screens = true),
            shelf("audio", T("speak", "audio", Door.Opens), T("audio_save", "audio"))),
        problems::add,
    )
    private fun ToolBook.names(all: Boolean = false) = offered(all = all).map { it.name }

    @Test fun `closed groups show their doors only, in the fixed order`() {
        val b = usual()
        assertEquals(listOf("wait", "web_search", "phone_open", "web_open", "web_look", "speak"), b.names())
        assertEquals("short phone_open", b.offered().first { it.name == "phone_open" }.description)
        assertEquals(listOf("wait", "web_search", "hand_to_user", "phone_open", "phone_tap", "web_open", "web_tap", "web_look", "speak", "audio_save"), b.names(all = true))
    }

    @Test fun `opening a group leaves the list before it as it was, letter by letter`() {
        val b = usual()
        val before = b.offered().map { it.toString() }
        assertTrue(b.open("audio"))
        val after = b.offered().map { it.toString() }
        assertEquals(before.dropLast(1), after.take(before.size - 1))
        assertTrue(!b.open("audio"))
        assertEquals(setOf("audio"), b.expanded)
    }

    @Test fun `a closed tool called from memory opens its group and a reader does not`() {
        val b = usual()
        assertEquals(emptyList<String>(), b.openFor(b.find("web_look")!!, null))
        assertEquals(listOf("web"), b.openFor(b.find("web_tap")!!, null))
        assertEquals(setOf("web"), b.used)
        assertEquals(listOf("phone"), b.openFor(b.find("hand_to_user")!!, "phone"))
        assertEquals(setOf("web"), b.used)
        assertEquals(emptyList<String>(), b.openFor(b.find("hand_to_user")!!, "phone"))
    }

    @Test fun `extra steps stand at the end of the screens, and at the end when there are none`() {
        val b = usual()
        val extra = listOf(ToolBook.spec("do_steps", ToolSheet("x")))
        assertTrue(b.offered(extra).none { it.name == "do_steps" })
        b.open("web")
        assertEquals(listOf("wait", "web_search", "hand_to_user", "do_steps", "phone_open", "web_open", "web_tap", "web_look", "speak"), b.offered(extra).map { it.name })
        assertEquals(listOf("wait", "do_steps"), ToolBook(listOf(T("wait")), emptyList()).offered(extra).map { it.name })
    }

    @Test fun `one bad tool costs only itself`() {
        val b = ToolBook(listOf(T("wait")), listOf(
            shelf("one", T("wait"), T("send me"), T("do_steps"), T("good")),
            ToolShelf("two") { error("broken") }, shelf("one", T("again")), shelf("three", T("good"), T("last"), folds = false),
        ), problems::add)
        assertEquals(listOf("wait", "good", "last"), b.tools().map { it.name })
        assertEquals(6, problems.size)
    }

    @Test fun `a tool that comes back takes its old place and is a fresh one`() {
        var now = listOf(T("m_a"), T("m_b"))
        val b = ToolBook(listOf(T("wait")), listOf(ToolShelf("mcp:x", changes = true) { now }, shelf("plugin", T("plugin_p"), folds = false)))
        now = listOf(T("m_b"))
        b.refresh()
        assertEquals(listOf("wait", "m_b", "plugin_p"), b.names())
        now = listOf(T("m_b"), T("m_a"), T("m_c"))
        b.refresh()
        assertEquals(listOf("wait", "m_a", "m_b", "plugin_p", "m_c"), b.names())
        assertSame(now[1], b.find("m_a"))
    }

    @Test fun `what is gone for this task cannot be called, what is only hidden can`() {
        val gone = T("a").apply { available = false }
        val hidden = T("b").apply { offered = false }
        val b = ToolBook(listOf(gone, hidden), emptyList())
        assertEquals(emptyList<String>(), b.names())
        assertEquals(null, b.find("a"))
        assertSame(hidden, b.find("b"))
    }

    private val secrets = SecretText()
    private fun runner(book: ToolBook) = ToolRunner(book, FormerNames(book.tools().map { it.name }), secrets)
    private suspend fun ToolRunner.go(name: String, args: String = "{}") = run(Part.ToolCall("c", name, args), 1)

    @Test fun `an old or unknown name runs nothing and names what to use`() = runTest {
        val tap = T("phone_tap")
        val r = runner(ToolBook(listOf(tap), emptyList()))
        val old = r.go("tap")
        assertEquals("unknown_tool", old.error)
        assertTrue(old.content.textAt("message")!!.contains("phone_tap"))
        assertEquals("unknown_tool", r.go("Phone_tap").error)
        assertEquals("unknown_tool", r.go("finish").error)
        assertEquals(0, tap.ran.size)
    }

    @Test fun `bad arguments run nothing`() = runTest {
        val t = T("a", sheet = ToolSheet("d", mapOf("text" to JsonObject(emptyMap())), listOf("text")))
        val r = runner(ToolBook(listOf(t), emptyList()))
        for (args in listOf("{", "[]", "{}", """{"text":null}""", """{"text":"x","other":1}""")) assertEquals(args, "invalid_arguments", r.go("a", args).error)
        assertEquals(0, t.ran.size)
        r.go("a", """{"text":"x","reason":"because"}""")
        assertEquals(1, t.ran.size)
    }

    @Test fun `the reading door does not let a writing call through`() = runTest {
        val t = T("a")
        val r = runner(ToolBook(listOf(t, T("b", risk = Risk.Write)), emptyList()))
        assertEquals("not_a_read", r.read(Part.ToolCall("c", "a", """{"text":"new"}"""), 1).error)
        assertEquals("not_a_read", r.read(Part.ToolCall("c", "b", "{}"), 1).error)
        assertTrue(r.read(Part.ToolCall("c", "a", "{}"), 1).worked)
        assertEquals(1, t.ran.size)
    }

    @Test fun `a tool that breaks gives an answer, a stopped task does not`() = runTest {
        val book = ToolBook(listOf(T("bad") { error("no space") }, T("slow") { withTimeout(5) { delay(50) }; ToolExecution(OK) }, T("stop") { throw CancellationException("stop") }), emptyList())
        val r = runner(book)
        assertEquals("operation_failed", r.go("bad").error)
        assertEquals("operation_failed", r.go("slow").error)
        assertTrue(runCatching { r.go("stop") }.exceptionOrNull() is CancellationException)
    }

    @Test fun `the model sees a stand-in and only a writing tool gets the code back`() = runTest {
        secrets.code("482913")
        val type = T("phone_type_text", verb = Verb.TypeText) { ToolExecution(JsonObject(OK + ("typed" to it.getValue("text")))) }
        val open = T("web_open", verb = Verb.Navigate)
        val r = runner(ToolBook(listOf(type, open), emptyList()))
        val shown = r.go("phone_type_text", """{"text":"[code 1]"}""")
        assertEquals("482913", type.ran.single().textAt("text"))
        assertEquals("[code 1]", shown.content.textAt("typed"))
        r.go("web_open", """{"text":"https://x.example/?c=[code 1]"}""")
        assertEquals("https://x.example/?c=[code 1]", open.ran.single().textAt("text"))
    }

    @Test fun `the answer that opens a group says so`() = runTest {
        val b = usual()
        val r = runner(b)
        assertTrue(r.go("speak").content.textAt("moreTools")!!.contains("audio_save"))
        assertEquals(null, r.go("speak").content["moreTools"])
    }

    private companion object { val OK = Json.parseToJsonElement("""{"ok":true}""") as JsonObject }
}
