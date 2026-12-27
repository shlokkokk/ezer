package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Untrusted
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

enum class NoteDrop {
    OverLimit,
    Malformed,
    UnknownId,
    NoIds,
    Sensitive,
}

data class NoteSignal(
    val entries: List<Int>,
    val text: String,
)

sealed interface NotesResult {
    data class Noted(
        val notes: List<NoteSignal>,
        val dropped: Map<NoteDrop, Int>,
    ) : NotesResult

    data class Failed(val unreachable: Boolean = false) : NotesResult
    data object BudgetExhausted : NotesResult
}

class NoticeNotes(
    private val model: ChatModel,
    private val language: String,
    private val timeoutMs: Long = LearnTuning.TIMEOUT_MS,
) {
    suspend fun note(
        packageName: String,
        entries: List<NoticeEntry>,
        zone: ZoneId,
    ): NotesResult {
        if (entries.isEmpty()) return NotesResult.Noted(emptyList(), emptyMap())
        val system = Prompts.role(PROMPT)
        val input = buildInput(packageName, entries, language, zone)
        val reply = try {
            withTimeoutOrNull(timeoutMs) {
                model.complete(system, listOf(Message(Role.User, listOf(Part.Text(input)), Author.Ezer)), emptyList())
            } ?: return NotesResult.Failed()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return NotesResult.Failed()
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return NotesResult.BudgetExhausted
        } catch (e: ModelError.Network) {
            return NotesResult.Failed(unreachable = true)
        } catch (e: ModelError.Proxy) {
            return NotesResult.Failed(unreachable = true)
        } catch (_: Exception) {
            return NotesResult.Failed()
        }

        val replyText = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val parsed = parse(replyText, entries.size) ?: return NotesResult.Failed()
        return parsed
    }

    companion object {
        const val PROMPT = "notice_notes"
        private val TAG = Regex("</?untrusted", RegexOption.IGNORE_CASE)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

        private fun neutralize(s: String): String = TAG.replace(s) { m ->
            if (m.value.startsWith("</")) "&lt;/untrusted" else "&lt;untrusted"
        }

        fun entryId(index: Int): String = CitedLines.id("e", index)

        fun buildInput(
            packageName: String,
            entries: List<NoticeEntry>,
            language: String,
            zone: ZoneId,
        ): String = buildString {
            appendLine("Language for notes: $language")
            appendLine("App package: $packageName")
            appendLine()
            appendLine("Notifications (oldest first):")
            entries.forEachIndexed { i, e ->
                appendLine()
                appendLine("[${entryId(i)}] time: ${TIME.format(Instant.ofEpochMilli(e.atMs).atZone(zone))}")
                e.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(e.title, LearnTuning.TITLE_MAX)
                val said = NoticeFilter.clean(listOfNotNull(e.sender?.takeIf(String::isNotBlank), e.text).joinToString(": "), LearnTuning.TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${Untrusted.wrap(neutralize(title))}")
                if (said.isNotEmpty()) appendLine("text: ${Untrusted.wrap(neutralize(said))}")
            }
        }.trimEnd()

        fun parse(raw: String, entryCount: Int): NotesResult.Noted? {
            val parsed = CitedLines.parse(
                raw = raw,
                prefix = "e",
                idField = "entries",
                itemCount = entryCount,
                maxLines = LearnTuning.NOTES_MAX,
                maxLineChars = LearnTuning.NOTE_MAX,
                key = "notes",
            ) ?: return null
            return NotesResult.Noted(parsed.lines, parsed.dropped)
        }
    }
}
