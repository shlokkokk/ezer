package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.RenderedRows
import com.shlok.ezer.core.miniapp.SqlRows
import com.shlok.ezer.core.model.TokenEstimate
import com.shlok.ezer.core.model.takeWhole
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Read-only SQL gate and compact table renderer for mini app queries. */
object ReadOnlySql {
    private const val INTERNAL = "_ezer_"
    private const val MAX_VALUE_CHARS = 200
    private val FORBIDDEN = setOf(
        "attach", "detach", "pragma", "insert", "update", "delete",
        "replace", "create", "drop", "alter", "vacuum", "reindex",
    )
    private val WORD = Regex("[a-zA-Z_][a-zA-Z0-9_]*")

    fun check(sql: String): String? {
        if (INTERNAL in sql.lowercase()) return "internal_table"
        val stripped = stripLiteralsAndComments(sql) ?: return "not_select"
        val trimmed = stripped.trim().let { if (it.endsWith(';')) it.dropLast(1).trim() else it }
        if (trimmed.isEmpty()) return "not_select"
        if (';' in trimmed) return "multiple_statements"
        val words = WORD.findAll(trimmed).map { it.value.lowercase() }.toList()
        val first = words.firstOrNull() ?: return "not_select"
        if (first != "select" && first != "with") return "not_select"
        if (words.any { it in FORBIDDEN || it.startsWith("pragma_") }) return "forbidden_keyword"
        return null
    }

    /** Strips comments and string/identifier literals; returns null on unterminated comment or quote. */
    private fun stripLiteralsAndComments(sql: String): String? {
        val out = StringBuilder(sql.length)
        var i = 0
        val n = sql.length
        while (i < n) {
            val c = sql[i]
            val next = if (i + 1 < n) sql[i + 1] else '\u0000'
            when {
                c == '-' && next == '-' -> {
                    i += 2
                    while (i < n && sql[i] != '\n') i++
                    out.append(' ')
                }
                c == '/' && next == '*' -> {
                    i += 2
                    var closed = false
                    while (i + 1 < n) {
                        if (sql[i] == '*' && sql[i + 1] == '/') {
                            i += 2
                            closed = true
                            break
                        }
                        i++
                    }
                    if (!closed) return null
                    out.append(' ')
                }
                c == '\'' || c == '"' -> {
                    val q = c
                    i++
                    var closed = false
                    while (i < n) {
                        if (sql[i] == q) {
                            if (i + 1 < n && sql[i + 1] == q) {
                                i += 2
                            } else {
                                i++
                                closed = true
                                break
                            }
                        } else {
                            i++
                        }
                    }
                    if (!closed) return null
                    out.append(" x ")
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    fun render(rows: ActionResult.Rows, maxRows: Int = 50, maxTokens: Int = 2_000): RenderedRows {
        val rawRows = rows.rows.map { r ->
            r.map { el ->
                when (el) {
                    is JsonNull -> null
                    is JsonPrimitive -> el.content
                    else -> el.toString()
                }
            }
        }
        return render(SqlRows(rows.columns, rawRows, rows.total), maxRows, maxTokens)
    }

    internal fun render(rows: SqlRows, maxRows: Int = 50, maxTokens: Int = 2_000): RenderedRows {
        val header = rows.columns.joinToString(" | ")
        val lines = mutableListOf(header)
        var shown = 0
        val total = maxOf(rows.total, rows.rows.size)
        var tokens = TokenEstimate.of(header)
        for (row in rows.rows.take(maxRows)) {
            val line = row.joinToString(" | ") { cell -> formatCell(cell) }
            val cost = TokenEstimate.of("\n" + line)
            if (tokens + cost > maxTokens) break
            lines += line
            tokens += cost
            shown++
        }
        return RenderedRows(lines.joinToString("\n"), shown, total, truncated = shown < total)
    }

    private fun formatCell(v: Any?): String {
        if (v == null) return ""
        val clean = v.toString().replace("\r\n", "\\n").replace('\n', ' ').replace("\r", "\\n")
        return if (clean.length <= MAX_VALUE_CHARS) clean else clean.takeWhole(MAX_VALUE_CHARS) + "…"
    }
}
