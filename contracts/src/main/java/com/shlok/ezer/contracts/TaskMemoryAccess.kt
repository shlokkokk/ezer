package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeDraftStore
import com.shlok.ezer.core.engine.memory.MemoryNote
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.TaskMemoryStore
import com.shlok.ezer.core.engine.screen.map.ScreenMapStore
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillFetch
import com.shlok.ezer.core.engine.skills.SkillNote
import kotlinx.coroutines.CoroutineScope

data class TaskRunNotes(
    val conversationId: String,
    val runId: String,
    val memoryNotes: List<MemoryNote> = emptyList(),
    val usedMemory: List<String> = emptyList(),
    val skillNotes: List<SkillNote> = emptyList(),
)

interface TaskMemoryAccess {
    val scope: CoroutineScope
    val skillFetch: SkillFetch
    fun store(): MemoryStore
    fun skills(): PersonalSkills
    fun profile(): ProfileStore
    fun appKnowledge(): AppKnowledgeDraftStore
    fun screenMaps(): ScreenMapStore
    fun taskMemory(): TaskMemoryStore
    fun publish(notes: TaskRunNotes)

    interface Owner {
        val taskMemoryAccess: TaskMemoryAccess
    }

    companion object {
        fun of(context: Context): TaskMemoryAccess =
            (context.applicationContext as? Owner)?.taskMemoryAccess
                ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TaskMemoryAccess.Owner")
    }
}
