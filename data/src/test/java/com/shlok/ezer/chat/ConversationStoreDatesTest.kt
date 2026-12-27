package com.shlok.ezer.chat

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.memory.MemoryNote
import com.shlok.ezer.core.engine.memory.NoteKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConversationStoreDatesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun forgettingAMemoryKeepsTheDateOfTheChat() {
        val dir = tmp.newFolder()
        val then = 1_700_000_000_000L
        ConversationStore(dir).apply {
            append("c1", Turn("order takeout", "ok", "succeeded", runId = "r1"))
            updateTurn("c1", "r1") { it.copy(memoryNotes = listOf(MemoryNote(NoteKind.added, "m1", "t1", "m1"))) }
        }
        val file = File(dir, "c1.json")
        assertTrue(file.setLastModified(then))
        val store = ConversationStore(dir)

        store.stripMemory(setOf("m1"))

        assertTrue(store.turns("c1").single().memoryNotes.isEmpty())
        assertEquals(then, file.lastModified())
        assertEquals(then, store.list().single().updatedAt)
    }
}
