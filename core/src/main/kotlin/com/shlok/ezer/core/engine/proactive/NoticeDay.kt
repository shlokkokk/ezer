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
        ): String {
            val sb = StringBuilder()
            sb.append("Language: ").append(language).append("\nNotes:")
            notes.forEachIndexed { idx, n ->
                val time = TIME.format(Instant.ofEpochMilli(n.fromMs).atZone(zone))
                val label = NoticeFilter.appName(appLabel(n.packageName), n.packageName)
                val body = buildString {
                    append(noteId(idx)).append(" ").append(time).append(" [").append(label).append("]")
                    if (!n.title.isNullOrBlank()) append(" ").append(neutralize(n.title))
                    append(": ").append(neutralize(n.text))
                }
                sb.append('\n').append(Untrusted.wrap(body))
            }
            return sb.toString()
        }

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
