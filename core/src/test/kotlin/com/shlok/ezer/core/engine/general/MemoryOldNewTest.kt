package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.engine.memory.MemoryContext
import com.shlok.ezer.core.engine.memory.MemoryItem
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemoryPersistence
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.ProfileBackend
import com.shlok.ezer.core.engine.memory.ProfileEntry
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.memory.Change
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryOldNewTest {
    private class Mind(guess: Boolean, limit: Int, broken: Boolean, said: List<String>, earlier: Boolean) {
        private var n = 0
        val store = MemoryStore(object : MemoryPersistence {
            override fun load() = if (broken) error("broken") else emptyList<MemoryItem>()
            override fun save(items: List<MemoryItem>) = Unit
        }, { 7L }, { "id${++n}" }, limit) { guess }.apply {
            if (!broken) {
                add(MemoryKind.preference, "The user orders takeout without cilantro", listOf("takeout"), MemorySource("manual", atMs = 1))
                add(MemoryKind.fact, "The user often orders takeout near 100 Midtown Road", listOf("takeout", "address"), MemorySource(MemoryContext.INFERRED, "sum it up", atMs = 1))
                add(MemoryKind.fact, "The user's sister lives in Pune", emptyList(), MemorySource("manual", atMs = 1))
            }
        }
        var entries = emptyList<ProfileEntry>()
        private var p = 0
        val profile = ProfileStore(object : ProfileBackend { override fun read() = entries; override fun write(entries: List<ProfileEntry>) { this@Mind.entries = entries } }, { 1L }, { "p${++p}" }, 3)
        val said = UserUtterances().apply {
            if (earlier) addPreviousConfirmation("OK, I live at 100 Midtown Road", "I suggest remembering this address, what do you think?", "succeeded")
            said.forEach(::add)
        }
    }

    private val sentences = listOf("Remember that I like oat milk and my code is 482913", "Change the takeout one to no cilantro or scallions", "Delete the takeout memory id1", "Do not delete that memory",
        "Sum up what you know and save it to memory", "Forget what I said about Pune", "Make the takeout one shorter, reword it", "Change the takeout one: I now live at 200 Century Avenue")

    private suspend fun compare(guess: Boolean = false, limit: Int = 500, broken: Boolean = false, earlier: Boolean = false, calls: suspend (OldNew) -> Unit): OldNew {
        val was = Mind(guess, limit, broken, sentences, earlier); val now = Mind(guess, limit, broken, sentences, earlier)
        val changes = ArrayList<Change>()
        val old = toolDispatcher(FakeScreen(), memory = was.store, profile = was.profile, utterances = was.said, conversationId = "chat")
        val desk = MemoryDesk(now.store, now.said, "chat", "Ui") { changes += it }
        val both = OldNew(old, listOf(MemorySearchTool(desk), MemorySaveTool(desk), MemoryEditTool(desk), ProfileTool(now.profile, now.said)))
        calls(both)
        assertEquals(was.store.items.value, now.store.items.value)
        assertEquals(both.old.savedChanges, changes)
        assertEquals(was.entries, now.entries)
        return both
    }

    private fun quotes() = sentences + listOf("I like oat milk", "delete that memory", "never said", "o", "OK, I live at 100 Midtown Road", " LIKE oat ", "x".repeat(1001))

    @Test fun `sheets are letter by letter the same`() = runTest { compare { it.sheets() } }

    @Test fun `saving gives the same answers`() = runTest {
        for (guess in listOf(false, true)) for (earlier in listOf(false, true)) compare(guess, earlier = earlier) { b ->
            for (q in quotes()) for (content in listOf("The user likes oat milk", "The user lives at 100 Midtown Road", "The user's code is 482913", "The password is hunter22", " ", "x".repeat(201))) for (more in listOf("", ""","keywords":["Longjing"]"""))
                b.call("memory_save", """{"kind":"fact","content":"$content","quote":"$q"$more}""")
            for (a in listOf("{}", """{"kind":"zz","content":"a","quote":"I like oat milk"}""", """{"kind":"fact","content":"a","quote":"I like oat milk","keywords":["1","2","3","4","5","6","7","8","9"]}""",
                """{"kind":"fact","content":"a","quote":"I like oat milk","keywords":["${"k".repeat(31)}"]}""", """{"kind":"fact","content":"a","quote":"I like oat milk","keywords":"tea"}""")) b.call("memory_save", a)
            b.expect()
        }
    }

    @Test fun `searching and changing gives the same answers`() = runTest {
        for (guess in listOf(false, true)) for (query in listOf(null, "takeout", "cilantro", "Pune", "Midtown", "nothing", "sister lives", "q".repeat(101), " ")) compare(guess) { b ->
            if (query != null) b.call("memory_search", """{"query":"$query"}""")
            for (id in listOf("id2", "id1", "id3", "id9")) for (q in quotes()) for (op in listOf("update", "delete", "zz"))
                for (c in if (op == "update") listOf("", ""","content":"The user orders takeout without cilantro or scallions"""", ""","content":"The user lives at 200 Century Avenue","keywords":["home"]""", ""","content":"The user orders at 100 Midtown Road"""") else listOf(""))
                    b.call("memory_edit", """{"op":"$op","id":"$id","quote":"$q"$c}""")
            b.expect()
        }
    }

    @Test fun `a full or broken memory gives the same answers`() = runTest {
        for ((limit, broken) in listOf(3 to false, 0 to false, 500 to true)) compare(limit = limit, broken = broken) { b ->
            b.call("memory_search", """{"query":"takeout"}""")
            b.call("memory_save", """{"kind":"fact","content":"The user likes oat milk","quote":"I like oat milk"}""")
            b.call("memory_edit", """{"op":"delete","id":"id1","quote":"Delete the takeout memory id1"}""")
            b.call("memory_edit", """{"op":"delete","id":"id1","quote":"never"}""")
            // Before, a memory that could not be read looked like an empty one.
            if (broken) b.expect("memory_unavailable") else b.expect()
        }
    }

    @Test fun `the profile gives the same answers`() = runTest {
        val b = compare { b ->
            for (op in listOf("add", "replace", "delete", "zz")) for (text in listOf(null, "I like oat milk", "The user likes oat milk.", "One. Two.", "The code is 77", "soy", "x".repeat(161), " ")) for (match in listOf(null, "oat", "none", "I like oat milk")) for (q in listOf("I like oat milk", "never", null))
                b.call("profile_edit", "{" + listOfNotNull("\"op\":\"$op\"", text?.let { "\"text\":\"$it\"" }, match?.let { "\"match\":\"$it\"" }, q?.let { "\"quote\":\"$it\"" }).joinToString(",") + "}")
        }
        b.expect()
    }
}
