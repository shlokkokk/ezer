package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.RenderedRows
import com.shlok.ezer.core.engine.model.TokenEstimate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Queries the model writes itself: only ones that read, and only from the tables of the mini app. */
object ReadOnlySql {
    /** The tables Ezer keeps for itself in each database start with this. */
    private const val INTERNAL = "_ezer_"
    private const val CELL_CHARS = 200
    private const val WORD_CHAR = "[A-Za-z0-9_$]"
    private val STARTS_READING = Regex("(?:SELECT|WITH)(?!$WORD_CHAR)", RegexOption.IGNORE_CASE)
    private val CHANGES = Regex("(?<!$WORD_CHAR)(?:ATTACH|DETACH|PRAGMA|INSERT|UPDATE|DELETE|REPLACE|CREATE|DROP|ALTER|VACUUM|REINDEX)(?!$WORD_CHAR)", RegexOption.IGNORE_CASE)

    /** Why [sql] is not run, null when it may be. */
    fun check(sql: String): String? {
        val parts = Parts.of(sql) ?: return "not_select"
        val code = parts.code.trim().removeSuffix(";").trimEnd()
        return when {
            ';' in code -> "multiple_statements"
            !STARTS_READING.matchesAt(code, 0) -> "not_select"
            CHANGES.containsMatchIn(code) -> "forbidden_keyword"
            // Also in quotes, as a table may be named like that.
            (parts.quoted + code).any { it.contains(INTERNAL, ignoreCase = true) } -> "internal_table"
            else -> null
        }
    }

    /** [code]: without comments and without what is in quotes, which is in [quoted]. */
    private class Parts(val code: String, val quoted: List<String>) {
        companion object {
            /** Null when a comment or a quote has no end. */
            fun of(sql: String): Parts? {
                val code = StringBuilder()
                val quoted = ArrayList<String>()
                var at = 0
                while (at < sql.length) {
                    val c = sql[at]
                    val end = when {
                        sql.startsWith("--", at) -> sql.indexOf('\n', at).let { if (it < 0) sql.length else it }
                        sql.startsWith("/*", at) -> (sql.indexOf("*/", at + 2).takeIf { it >= 0 } ?: return null) + 2
                        c == '\'' || c == '"' -> (closing(sql, at) ?: return null).also { quoted += sql.substring(at + 1, it).replace("$c$c", "$c") } + 1
                        else -> at
                    }
                    code.append(if (end == at) c else ' ')
                    at = maxOf(end, at + 1)
                }
                return Parts(code.toString(), quoted)
            }

            /** Where the quote that opens at [start] ends. Two in a row are one inside the text. */
            private fun closing(sql: String, start: Int): Int? {
                var at = start + 1
                while (true) {
                    at = sql.indexOf(sql[start], at).takeIf { it >= 0 } ?: return null
                    if (sql.getOrNull(at + 1) != sql[start]) return at
                    at += 2
                }
            }
        }
    }

    /** One line for each row, as many as fit. */
    fun render(rows: ActionResult.Rows, maxRows: Int = 50, maxTokens: Int = 2_000): RenderedRows {
        val header = rows.columns.joinToString(" | ")
        var left = maxTokens - TokenEstimate.of(header)
        val lines = rows.rows.asSequence().take(maxRows).map { row -> "\n" + row.joinToString(" | ", transform = ::cell) }
            .takeWhile { line -> TokenEstimate.of(line).let { cost -> (cost <= left).also { left -= cost } } }.toList()
        val total = maxOf(rows.total, rows.rows.size)
        return RenderedRows(lines.joinToString("", header), lines.size, total, truncated = lines.size < total)
    }

    private fun cell(v: JsonElement): String {
        val text = if (v is JsonNull) "" else (v as? JsonPrimitive)?.content ?: v.toString()
        val line = text.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\\n")
        return if (line.length <= CELL_CHARS) line else line.takeWhole(CELL_CHARS) + "…"
    }
}
