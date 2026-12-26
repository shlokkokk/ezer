package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

object StopPhrases {
    const val CANCELLED_HEADER = "Cancelled"

    fun localizeCancelledHeader(language: String?): String = when (language?.lowercase()) {
        "zh" -> "\u5DF2\u53D6\u6D88"
        "ja" -> "\u30AD\u30E3\u30F3\u30BB\u30EB"
        "es" -> "Cancelado"
        "fr" -> "Annule"
        else -> CANCELLED_HEADER
    }
}

object StopSummary {
    const val DEFAULT_TIMEOUT_MS = 12_000L
    const val MAX_REPLY = 1_200
    const val MAX_LINES = 60
    const val MAX_READS = 2
    const val READ_CHARS = 800
    const val NOTE_CHARS = 120
    const val DRAFT_CHARS = 1_200

    suspend fun summarize(
        model: ChatModel,
        goal: String,
        recentNotes: List<String>,
        reads: List<String> = emptyList(),
        draft: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String? {
        val notesBlock = recentNotes.takeLast(MAX_LINES).joinToString("\n") { it.take(NOTE_CHARS) }
        val readsBlock = reads.takeLast(MAX_READS).joinToString("\n---\n") { it.take(READ_CHARS) }
        val draftBlock = draft?.take(DRAFT_CHARS).orEmpty()
        val prompt = buildString {
            append("Goal: ").append(goal)
            if (notesBlock.isNotBlank()) append("\nSteps taken:\n").append(notesBlock)
            if (readsBlock.isNotBlank()) append("\nLatest reads:\n").append(readsBlock)
            if (draftBlock.isNotBlank()) append("\nPartial draft:\n").append(draftBlock)
        }
        val system = try {
            Prompts.role("stop_summary")
        } catch (_: Exception) {
            "Summarize what was done before the user cancelled the task."
        }
        return withTimeoutOrNull(timeoutMs) {
            try {
                val reply = model.complete(
                    system = system,
                    messages = listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.Ezer)),
                    tools = emptyList(),
                )
                reply.parts.filterIsInstance<Part.Text>()
                    .joinToString("\n") { it.text }
                    .trim()
                    .take(MAX_REPLY)
                    .takeIf { it.isNotEmpty() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
}
