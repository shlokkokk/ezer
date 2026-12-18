package com.shlok.ezer.chat

import com.shlok.ezer.core.agent.Turn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

object PersonalHistoryImport {
    const val CONVERSATION_ID = "personal-main"

    @Serializable internal data class Message(val role: String, val text: String, val at: Long = 0)
    @Serializable internal data class State(val messages: List<Message> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }

    
    fun run(filesDir: File, store: ConversationStore, title: String): Boolean {
        val dir = File(filesDir, "personal")
        val file = File(dir, "main-v1.json").takeIf { it.isFile } ?: File(dir, "main-v1.json.bak").takeIf { it.isFile }
        if (file == null) {
            if (dir.isDirectory) cleanReplays(dir)
            return false
        }
        val state = runCatching { json.decodeFromString<State>(file.readText()) }.getOrNull() ?: return false
        val imported = store.import(CONVERSATION_ID, turns(state.messages))
        if (imported) store.rename(CONVERSATION_ID, title)
        File(dir, "main-v1.json").delete()
        File(dir, "main-v1.json.bak").delete()
        cleanReplays(dir)
        return imported
    }

    private fun cleanReplays(dir: File) {
        File(dir, "replays").deleteRecursively()
        dir.delete()
    }

    
    internal fun turns(messages: List<Message>): List<Turn> {
        val out = mutableListOf<Turn>()
        val lead = mutableListOf<String>()
        for (m in messages) {
            val text = m.text.trim()
            if (text.isEmpty()) continue
            if (m.role == "user") {
                out += Turn(userText = text, status = "succeeded", atMs = m.at.takeIf { it > 0 })
            } else if (out.isEmpty()) {
                lead += text
            } else {
                val last = out.last()
                out[out.lastIndex] = last.copy(outcome = listOf(last.outcome, text).filter { it.isNotEmpty() }.joinToString("\n\n"))
            }
        }
        if (lead.isNotEmpty() && out.isNotEmpty()) {
            out[0] = out[0].copy(outcome = (lead + out[0].outcome).filter { it.isNotEmpty() }.joinToString("\n\n"))
        }
        return out
    }

}
