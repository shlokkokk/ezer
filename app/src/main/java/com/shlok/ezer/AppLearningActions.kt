package com.shlok.ezer

import android.content.Context
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.ui.LearningActions
import com.shlok.ezer.memory.MemoryOpen
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.memory.RunNotes
import com.shlok.ezer.memory.restoredStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AppLearningActions(private val context: Context, private val memory: MemoryRuntime) : LearningActions {
    private val store get() = memory.store()
    private val skills get() = memory.skills()

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    override suspend fun undo(token: String) = io { store.undo(token) }
    override fun viewSkill(draftId: String) = memory.requestOpen(MemoryOpen(draftId))
    override suspend fun restoreSkill(name: String) {
        io {
            skills.update(name) {
                it.copy(status = it.restoredStatus(), outcomes = emptyList())
            }
        }
    }
    override suspend fun deleteSkill(name: String) = io { skills.remove(name) }
    override suspend fun save(notes: RunNotes) {
        memory.publish(notes)
        io {
            runCatching {
                ConversationStore.shared(context).updateTurn(notes.conversationId, notes.runId) {
                    it.copy(memoryNotes = notes.memoryNotes, usedMemory = notes.usedMemory, skillNotes = notes.skillNotes)
                }
            }
        }
    }
}
