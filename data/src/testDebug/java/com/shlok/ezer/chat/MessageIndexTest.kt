package com.shlok.ezer.chat

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.general.text.FoldedText
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MessageIndexTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var store: ConversationStore
    private lateinit var file: File

    @Before fun open() {
        file = File(tmp.root, "index/messages.db")
        store = ConversationStore(tmp.newFolder("chats"))
        store.search.index = MessageIndex(file)
    }

    @After fun close() = store.search.clear()

    private fun say(id: String, words: String, answer: String = "Done") {
        store.append(id, Turn(words, answer, status = "done", atMs = 1))
        store.setTitle(id, "Chat $id")
    }

    private fun found(query: String) = runBlocking { store.search.search(query, store.list(includeArchived = true)) }.hits

    @Test fun partsOfWordsAccentsAndEveryScript() {
        say("a", "Plan the birthday party in München at 10:30")
        say("b", "मुझे जन्मदिन की याद दिलाना")
        say("c", "周末去杭州看朋友")
        say("d", "Straße and naïve café")
        for ((query, id) in listOf("birth" to "a", "irthd" to "a", "munchen" to "a", "MÜN" to "a", "10:30" to "a", "party plan" to "a",
            "जन्म" to "b", "杭州" to "c", "州" to "c", "cafe" to "d", "naive" to "d")) assertEquals(query, listOf(id), found(query).map { it.id })
        val direct = MessageIndex(file)
        for (t in listOf("irthd", "10:30", "州", "nothing")) assertTrue("The index answers itself: $t", direct.find(listOf(t)) != null)
        assertEquals(setOf("a"), direct.find(listOf("irthd"))!!.byTerm.single())
        assertTrue(found("30:10").isEmpty() && found("birthdayx").isEmpty())
        assertTrue("The words around the hit", found("munchen").single().snippet!!.contains("München"))
        assertEquals(ChatTarget.Message(0, null), found("munchen").single().target)
    }

    @Test fun editsAndDeletionsCountAtOnce() {
        say("a", "buy oranges")
        assertEquals(1, found("oranges").size)
        assertTrue(store.editTurnUserText("a", 0, "buy lemons"))
        assertTrue(found("oranges").isEmpty())
        assertEquals(1, found("lemon").size)
        store.delete("a")
        assertTrue(found("lemon").isEmpty())
        runBlocking { store.search.prepare(store.list(includeArchived = true)) }
        assertTrue("Nothing of it stays on the disk", MessageIndex(file).stamps().isEmpty())
    }

    @Test fun codesAndKeysAreNotWrittenDown() {
        say("a", "482913 is your OTP for the bank", "Use sk-abcdefghijklmnopqrstuv")
        assertEquals(1, found("bank").size)
        assertTrue(found("482913").isEmpty() && found("abcdefghijklm").isEmpty())
        val stored = File(file.path).readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("482913" in stored || "abcdefghijklm" in stored)
    }

    @Test fun aBrokenIndexIsBuiltAgain() {
        say("a", "buy oranges")
        assertEquals(1, found("oranges").size)
        store.search.clear()
        file.parentFile!!.mkdirs()
        file.writeText("this is no database ".repeat(200))
        assertEquals("Read from the conversations for once", 1, found("oranges").size)
        assertEquals(1, found("oranges").size)
        assertEquals(setOf("a"), MessageIndex(file).stamps().keys)
    }

    @Test fun tenThousandMessagesAreFast() {
        val index = MessageIndex(file)
        val words = listOf("birthday", "invoice", "holiday", "weather", "doctor", "meeting", "recipe", "station", "garden", "music")
        repeat(100) { chat ->
            index.put("c$chat", "1", List(100) { i -> MessageIndex.Said("Message $i about the ${words[(chat + i) % 10]} and the ${words[(chat * i) % 10]} number ${chat * 100 + i}", ChatTarget.Message(i, null)) })
        }
        index.find(listOf("birth"))
        val terms = listOf(listOf("irthday"), listOf("number", "invoice"), listOf("m"), listOf("9999"))
        for (t in terms) {
            assertTrue("$t gets an answer", index.find(t) != null)
            val times = List(5) { val from = System.nanoTime(); index.find(t); (System.nanoTime() - from) / 1_000_000 }.sorted()
            println("find $t: $times ms")
            assertTrue("$t took $times ms", times[2] < 100)
        }
        assertEquals(setOf("c99"), index.find(listOf("9999"))!!.byTerm.single())
        index.clear()
    }

    @Test fun aRowKnowsItsPlace() {
        for (t in listOf(ChatTarget.Message(3, null), ChatTarget.Message(3, 2), ChatTarget.Reply(1, 0, true), ChatTarget.Reply(1, 4, false), ChatTarget.Status(9), ChatTarget.Files(2), ChatTarget.Call("a b")))
            assertEquals(t, MessageIndex.read(MessageIndex.write(t)))
        assertEquals("caf", FoldedText.fold("Caf"))
    }
}
