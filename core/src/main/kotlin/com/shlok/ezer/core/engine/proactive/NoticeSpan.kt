package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.ChatModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Has the model turn the lines of days into a week, or those of weeks into a month. */
class NoticeSpan(private val model: ChatModel, private val language: String, private val timeoutMs: Long = LearnTuning.SPAN_TIMEOUT_MS) {
    suspend fun digest(kind: SpanKind, start: Long, input: List<SpanInput>, appLabel: (String) -> String): DayResult {
        require(input.isNotEmpty()) { "empty input" }
        return model.askDigest(prompt(kind), buildInput(kind, start, input, language, appLabel), timeoutMs) { parse(it, input.size) }
    }

    companion object {
        const val PROMPT_WEEK = "notice_week"
        const val PROMPT_MONTH = "notice_month"
        private const val ID = "d"
        private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd (EEE)", Locale.ENGLISH)
        private val MONTH = DateTimeFormatter.ofPattern("yyyy-MM", Locale.ENGLISH)

        fun prompt(kind: SpanKind): String = when (kind) {
            SpanKind.Week -> PROMPT_WEEK
            SpanKind.Month -> PROMPT_MONTH
        }

        fun lineId(index: Int): String = CitedLines.id(ID, index)

        private fun date(day: Long): String = DATE.format(LocalDate.ofEpochDay(day))

        private fun week(start: Long): String = "${date(start)} to ${date(start + 6)}"

        fun buildInput(kind: SpanKind, start: Long, input: List<SpanInput>, language: String, appLabel: (String) -> String): String {
            val (time, what) = when (kind) {
                SpanKind.Week -> "Week: ${week(start)}" to "Lines from the daily digests of this week (oldest day first):"
                SpanKind.Month -> "Month: ${MONTH.format(LocalDate.ofEpochDay(start))}" to "Lines from the weekly digests of this month (oldest week first):"
            }
            val blocks = input.mapIndexed { i, part ->
                val from = if (kind == SpanKind.Week) "date: ${date(part.from)}" else "week: ${week(part.from)}"
                val apps = part.line.apps.map { NoticeFilter.appName(appLabel(it), it) }.filter(String::isNotEmpty).distinct()
                val by = if (apps.isEmpty()) "" else apps.joinToString(", ", prefix = ", apps: ")
                "[${lineId(i)}] $from$by\nline: ${quoted(NoticeFilter.clean(part.line.text, LearnTuning.SPAN_LINE_MAX))}"
            }
            return (listOf("Language for the digest: $language\n$time", what) + blocks).joinToString("\n\n")
        }

        fun parse(raw: String, count: Int): DayResult.Done? =
            CitedLines.parse(raw, key = "lines", ID, count, LearnTuning.SPAN_LINES_MAX, LearnTuning.SPAN_LINE_MAX)
                ?.let { DayResult.Done(it.lines, it.dropped, it.brief) }
    }
}
