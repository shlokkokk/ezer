package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.ChatModel
import java.time.ZoneId

/** What came of writing a day, week or month. */
sealed interface DayResult {
    data class Done(val lines: List<NoteSignal>, val dropped: Map<NoteDrop, Int>, val brief: String? = null) : DayResult
    data class Failed(val unreachable: Boolean = false) : DayResult
    data object BudgetExhausted : DayResult
}

/** Asks for a day, week or month and reads the answer with [read]. */
internal suspend fun ChatModel.askDigest(prompt: String, input: String, timeoutMs: Long, read: (String) -> DayResult.Done?): DayResult =
    when (val asked = askOnce(prompt, input, timeoutMs)) {
        is Asked.Answer -> read(asked.text) ?: DayResult.Failed()
        Asked.BudgetExhausted -> DayResult.BudgetExhausted
        is Asked.Failed -> DayResult.Failed(asked.unreachable)
    }

/** Has the model turn the notes of one day into a few lines. */
class NoticeDay(private val model: ChatModel, private val language: String, private val timeoutMs: Long = LearnTuning.TIMEOUT_MS) {
    suspend fun digest(notes: List<DigestNote>, zone: ZoneId, appLabel: (String) -> String): DayResult {
        require(notes.size in 1..LearnTuning.DAY_NOTES_MAX) { "notes ${notes.size}" }
        return model.askDigest(PROMPT, buildInput(notes, language, zone, appLabel), timeoutMs) { parse(it, notes.size) }
    }

    companion object {
        const val PROMPT = "notice_day"
        private const val ID = "s"

        fun noteId(index: Int): String = CitedLines.id(ID, index)

        fun buildInput(notes: List<DigestNote>, language: String, zone: ZoneId, appLabel: (String) -> String): String {
            val blocks = notes.mapIndexed { i, n ->
                val app = NoticeFilter.appName(appLabel(n.packageName), n.packageName)
                val time = setOf(clock(n.fromMs, zone), clock(n.toMs, zone)).joinToString("-")
                listOfNotNull(
                    "[${noteId(i)}] app: $app, time: $time",
                    quotedLine("chat", NoticeFilter.clean(n.title.orEmpty(), LearnTuning.CONTACT_NAME_MAX)),
                    "note: ${quoted(NoticeFilter.clean(n.text, LearnTuning.NOTE_MAX))}",
                ).joinToString("\n")
            }
            return (listOf("Language for the digest: $language", "Notes from today (oldest first):") + blocks).joinToString("\n\n")
        }

        fun parse(raw: String, noteCount: Int): DayResult.Done? =
            CitedLines.parse(raw, key = "lines", ID, noteCount, LearnTuning.DAY_LINES_MAX, LearnTuning.DAY_LINE_MAX)
                ?.let { DayResult.Done(it.lines, it.dropped, it.brief) }
    }
}
