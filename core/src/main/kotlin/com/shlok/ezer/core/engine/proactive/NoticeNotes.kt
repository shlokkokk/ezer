package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.ChatModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A sentence and the numbers of what it was made from. */
data class NoteSignal(val entries: List<Int>, val text: String)

/** Why a sentence of the model was not used. */
enum class NoteDrop { OverLimit, Malformed, UnknownId, NoIds, Sensitive }

sealed interface NotesResult {
    data class Noted(val notes: List<NoteSignal>, val dropped: Map<NoteDrop, Int>) : NotesResult
    data class Failed(val unreachable: Boolean = false) : NotesResult
    data object BudgetExhausted : NotesResult
}

/** Has the model sum up what one app has shown. */
class NoticeNotes(private val model: ChatModel, private val language: String, private val timeoutMs: Long = LearnTuning.TIMEOUT_MS) {
    suspend fun note(packageName: String, entries: List<NoticeEntry>, zone: ZoneId): NotesResult {
        require(entries.size in 1..LearnTuning.NOTES_BATCH_MAX) { "batch size ${entries.size}" }
        require(entries.all { it.packageName == packageName }) { "one app per batch" }
        return when (val asked = model.askOnce(PROMPT, buildInput(packageName, entries, language, zone), timeoutMs)) {
            is Asked.Answer -> parse(asked.text, entries.size) ?: NotesResult.Failed()
            Asked.BudgetExhausted -> NotesResult.BudgetExhausted
            is Asked.Failed -> NotesResult.Failed(asked.unreachable)
        }
    }

    companion object {
        const val PROMPT = "notice_notes"
        private const val ID = "e"

        fun entryId(index: Int): String = CitedLines.id(ID, index)

        fun buildInput(packageName: String, entries: List<NoticeEntry>, language: String, zone: ZoneId): String {
            val head = "Language for notes: $language\nApp package: $packageName\n\nNotifications (oldest first):"
            val blocks = entries.mapIndexed { i, e ->
                val title = NoticeFilter.clean(e.title, LearnTuning.TITLE_MAX)
                val said = NoticeFilter.clean(if (e.sender.isNullOrBlank()) e.text else "${e.sender}: ${e.text}", LearnTuning.TEXT_MAX)
                listOfNotNull(
                    "[${entryId(i)}] time: ${clock(e.atMs, zone)}",
                    chatLine(e.group),
                    quotedLine("title", title),
                    quotedLine("text", said),
                ).joinToString("\n")
            }
            return (listOf(head) + blocks).joinToString("\n\n")
        }

        fun parse(raw: String, entryCount: Int): NotesResult.Noted? =
            CitedLines.parse(raw, key = "notes", ID, entryCount, LearnTuning.NOTES_MAX, LearnTuning.NOTE_MAX)
                ?.let { NotesResult.Noted(it.lines, it.dropped) }
    }
}

// Shared by everything here that writes to the model

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

internal fun clock(atMs: Long, zone: ZoneId): String = CLOCK.format(Instant.ofEpochMilli(atMs).atZone(zone))

internal fun chatLine(group: Boolean?): String? = group?.let { if (it) "chat: group" else "chat: private" }

internal fun quotedLine(name: String, words: String): String? = if (words.isEmpty()) null else "$name: ${quoted(words)}"
