package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Untrusted
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

class NoticeSpan(
    private val model: ChatModel,
    private val language: String,
    private val timeoutMs: Long = LearnTuning.SPAN_TIMEOUT_MS,
) {
    suspend fun digest(
        kind: SpanKind,
        start: Long,
        input: List<SpanInput>,
        appLabel: (String) -> String,
    ): DayResult {
        if (input.isEmpty()) return DayResult.Done(emptyList())
        val system = Prompts.role(prompt(kind))
        val text = buildInput(kind, start, input, language, appLabel)
        val reply = try {
            withTimeoutOrNull(timeoutMs) {
                model.complete(system, listOf(Message(Role.User, listOf(Part.Text(text)), Author.Ezer)), emptyList())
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
        val parsed = parse(replyText, input.size) ?: return DayResult.Failed()
        return parsed
    }

    companion object {
        const val PROMPT_WEEK = "notice_week"
        const val PROMPT_MONTH = "notice_month"
        private val TAG = Regex("</?untrusted", RegexOption.IGNORE_CASE)
        private val DATE = DateTimeFormatter.ISO_LOCAL_DATE.withLocale(Locale.ENGLISH)

        private fun neutralize(s: String): String = TAG.replace(s) { m ->
            if (m.value.startsWith("</")) "&lt;/untrusted" else "&lt;untrusted"
        }

        fun prompt(kind: SpanKind): String = when (kind) {
            SpanKind.Week -> PROMPT_WEEK
            SpanKind.Month -> PROMPT_MONTH
        }

        fun lineId(index: Int): String = CitedLines.id("d", index)

        fun buildInput(
            kind: SpanKind,
            start: Long,
            input: List<SpanInput>,
            language: String,
            appLabel: (String) -> String,
        ): String {
            val sb = StringBuilder()
            sb.append("Period: ").append(kind.name.lowercase())
                .append(" starting ").append(DATE.format(LocalDate.ofEpochDay(start)))
            sb.append("\nLanguage: ").append(language).append("\nLines:")
            input.forEachIndexed { idx, si ->
                val apps = si.line.apps.joinToString(", ") { NoticeFilter.appName(appLabel(it), it) }
                val date = DATE.format(LocalDate.ofEpochDay(si.from))
                val body = buildString {
                    append(lineId(idx)).append(" ").append(date)
                    if (apps.isNotEmpty()) append(" [").append(apps).append("]")
                    append(": ").append(neutralize(si.line.text))
                }
                sb.append('\n').append(Untrusted.wrap(body))
            }
            return sb.toString()
        }

        fun parse(raw: String, count: Int): DayResult.Done? {
            val parsed = CitedLines.parse(
                raw = raw,
                prefix = "d",
                idField = "lines",
                itemCount = count,
                maxLines = LearnTuning.SPAN_LINES_MAX,
                maxLineChars = LearnTuning.SPAN_LINE_MAX,
            ) ?: return null
            return DayResult.Done(parsed.lines, parsed.dropped, parsed.brief)
        }
    }
}
