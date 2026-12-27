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

sealed interface DayResult {
    data class Done(
        val lines: List<NoteSignal>,
        val dropped: Map<NoteDrop, Int> = emptyMap(),
        val brief: String? = null,
    ) : DayResult

    data class Failed(val unreachable: Boolean = false) : DayResult
    data object BudgetExhausted : DayResult
}

class NoticeDay(
    private val model: ChatModel,
    private val language: String,
    private val timeoutMs: Long = LearnTuning.TIMEOUT_MS,
) {
    suspend fun digest(
        notes: List<DigestNote>,
        zone: ZoneId,
        appLabel: (String) -> String,
    ): DayResult {
        if (notes.isEmpty()) return DayResult.Done(emptyList())
        val system = Prompts.role(PROMPT)
        val input = buildInput(notes, language, zone, appLabel)
        val reply = try {
            withTimeoutOrNull(timeoutMs) {
                model.complete(system, listOf(Message(Role.User, listOf(Part.Text(input)), Author.Ezer)), emptyList())
            } ?: return DayResult.Failed()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return DayResult.Failed()
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return DayResult.BudgetExhausted
        } catch (e: ModelError.Network) {
            return DayResult.Failed(unreachable = true)
        } catch (e: ModelError.Proxy) {
            return DayResult.Failed(unreachable = true)
        } catch (_: Exception) {
            return DayResult.Failed()
        }

        val replyText = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val parsed = parse(replyText, notes.size) ?: return DayResult.Failed()
        return parsed
    }

    companion object {
        const val PROMPT = "notice_day"
        private val TAG = Regex("</?untrusted", RegexOption.IGNORE_CASE)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

        private fun neutralize(s: String): String = TAG.replace(s) { m ->
            if (m.value.startsWith("</")) "&lt;/untrusted" else "&lt;untrusted"
        }

        fun noteId(index: Int): String = CitedLines.id("s", index)

        fun buildInput(
            notes: List<DigestNote>,
            language: String,
            zone: ZoneId,
            appLabel: (String) -> String,
        ): String = buildString {
            appendLine("Language for the digest: $language")
            appendLine()
            appendLine("Notes from today (oldest first):")
            notes.forEachIndexed { i, n ->
                appendLine()
                val from = TIME.format(Instant.ofEpochMilli(n.fromMs).atZone(zone))
                val to = TIME.format(Instant.ofEpochMilli(n.toMs).atZone(zone))
                appendLine("[${noteId(i)}] app: ${NoticeFilter.appName(appLabel(n.packageName), n.packageName)}, time: ${if (from == to) from else "$from-$to"}")
                n.title?.let { NoticeFilter.clean(it, LearnTuning.CONTACT_NAME_MAX) }?.takeIf(String::isNotEmpty)?.let { appendLine("chat: ${Untrusted.wrap(neutralize(it))}") }
                appendLine("note: ${Untrusted.wrap(neutralize(NoticeFilter.clean(n.text, LearnTuning.NOTE_MAX)))}")
            }
        }.trimEnd()

        fun parse(raw: String, noteCount: Int): DayResult.Done? {
            val parsed = CitedLines.parse(
                raw = raw,
                prefix = "s",
                idField = "notes",
                itemCount = noteCount,
                maxLines = LearnTuning.DAY_LINES_MAX,
                maxLineChars = LearnTuning.DAY_LINE_MAX,
            ) ?: return null
            return DayResult.Done(parsed.lines, parsed.dropped, parsed.brief)
        }
    }
}
