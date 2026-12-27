package com.shlok.ezer.chat

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.remote.RemoteCompanion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteConversationReaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var dir: java.io.File
    private lateinit var store: ConversationStore
    private lateinit var reader: RemoteConversationReader

    @org.junit.Before
    fun setUp() {
        dir = tmp.newFolder("c")
        store = ConversationStore(dir)
        reader = RemoteConversationReader(store) { emptyList() }
    }

    @Test fun listsConversationsNewestFirstWithCounts() {
        val a = store.newConversation()
        val b = store.newConversation()
        store.append(a, Turn("first sentence A", "answer A", "succeeded"))
        store.append(b, Turn("first sentence B", "answer B", "failed", note = "reason"))
        store.append(b, Turn("second sentence B", "answer B2", "succeeded"))
        java.io.File(dir, "$a.json").setLastModified(1_000_000)
        java.io.File(dir, "$b.json").setLastModified(2_000_000)
        store.setPinned(a, true, at = 123)

        val list = reader.conversations(10)
        assertEquals(listOf(b, a), list.map { it.id })
        assertEquals("first sentence B", list[0].title)
        assertEquals(2, list[0].turnCount)
        assertEquals(123L, list[1].pinnedAtMs)
        assertEquals(1, list[1].turnCount)
        assertEquals(1, reader.conversations(1).size)
    }

    @Test fun pagesTurnsAndKeepsEmptyConversationDistinctFromMissing() {
        val id = store.newConversation()
        repeat(5) { i -> store.append(id, Turn("question $i", "answer $i", "succeeded")) }
        val page = reader.conversation(id, from = 2, limit = 2)!!
        assertEquals(5, page.total)
        assertEquals(2, page.from)
        assertEquals(listOf(2, 3), page.turns.map { it.index })
        assertEquals("question 2", page.turns[0].userText)
        assertNull(reader.conversation("missing-id", 0, 10))
    }

    @Test fun tailReadsTheNewestTurns() {
        val id = store.newConversation()
        repeat(5) { i -> store.append(id, Turn("question $i", "answer $i", "succeeded")) }
        val page = reader.conversation(id, RemoteCompanion.TAIL, 2)!!
        assertEquals(3, page.from)
        assertEquals(listOf(3, 4), page.turns.map { it.index })
    }

    @Test fun clipsLongFieldsAndMarksTheTurn() {
        val id = store.newConversation()
        store.append(id, Turn("g".repeat(RemoteCompanion.MAX_USER_TEXT + 10), "i".repeat(RemoteCompanion.MAX_OUTCOME + 10), "succeeded", note = "note"))
        val turn = reader.conversation(id, 0, 10)!!.turns.single()
        assertTrue(turn.truncated)
        assertTrue(turn.userText.endsWith("…"))
        assertTrue(turn.outcome?.endsWith("…") == true)
        assertEquals("note", turn.note)
    }

    @Test fun runningIsEmptyWithoutTasks() {
        assertTrue(reader.running().isEmpty())
    }
}
