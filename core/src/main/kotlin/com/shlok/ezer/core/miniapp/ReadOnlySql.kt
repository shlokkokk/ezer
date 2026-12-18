package com.shlok.ezer.core.miniapp

import com.shlok.ezer.core.model.TokenEstimate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

data class RenderedRows(val text: String, val shown: Int, val total: Int, val truncated: Boolean)

object ReadOnlySql {
    private val FORBIDDEN = Regex(
        "(?<![A-Za-z0-9_$])(ATTACH|DETACH|PRAGMA|INSERT|UPDATE|DELETE|REPLACE|CREATE|DROP|ALTER|VACUUM|REINDEX)(?![A-Za-z0-9_$])",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_WORD = Regex("^[A-Za-z0-9_$]+")
    private const val INTERNAL = "_ezer_"
    private const val MAX_VALUE_CHARS = 200

    
    fun check(sql: String): String? {
        val scanned = strip(sql) ?: return "not_select"
        val code = scanned.code.trim().removeSuffix(";").trimEnd()
        if (';' in code) return "multiple_statements"
        val first = FIRST_WORD.find(code)?.value?.uppercase()
        if (first != "SELECT" && first != "WITH") return "not_select"
        if (FORBIDDEN.containsMatchIn(code)) return "forbidden_keyword"
        if ((listOf(code) + scanned.quoted).any { INTERNAL in it.lowercase() }) return "internal_table"
        return null
    }

    
    private class Scanned(val code: String, val quoted: List<String>)

    
    private fun strip(sql: String): Scanned? {
        val code = StringBuilder(sql.length)
        val quoted = mutableListOf<String>()
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            when {
                c == '-' && sql.startsWith("--", i) -> {
                    val end = sql.indexOf('\n', i)
                    i = if (end < 0) sql.length else end
                    code.append(' ')
                }
                c == '/' && sql.startsWith("/*", i) -> {
                    val end = sql.indexOf("*/", i + 2)
                    if (end < 0) return null
                    i = end + 2
                    code.append(' ')
                }
                c == '\'' || c == '"' -> {
                    val body = StringBuilder()
                    var j = i + 1
                    while (true) {
                        if (j >= sql.length) return null
                        if (sql[j] == c) {
                            if (j + 1 < sql.length && sql[j + 1] == c) {
                                body.append(c)
                                j += 2
                                continue
                            }
                            break
                        }
                        body.append(sql[j])
                        j++
                    }
                    quoted += body.toString()
                    i = j + 1
                    code.append(' ')
                }
                else -> {
                    code.append(c)
                    i++
                }
            }
        }
        return Scanned(code.toString(), quoted)
    }

    
    fun render(rows: ActionResult.Rows, maxRows: Int = 50, maxTokens: Int = 2_000): RenderedRows {
        val header = rows.columns.joinToString(" | ")
        val text = StringBuilder(header)
        var tokens = TokenEstimate.of(header)
        var shown = 0
        for (row in rows.rows.take(maxRows)) {
            val line = "\n" + row.joinToString(" | ") { cell(it) }
            val cost = TokenEstimate.of(line)
            if (tokens + cost > maxTokens) break
            text.append(line)
            tokens += cost
            shown++
        }
        val total = maxOf(rows.total, rows.rows.size)
        return RenderedRows(text.toString(), shown, total, truncated = shown < total)
    }

    
    private fun cell(v: JsonElement): String {
        val raw = when (v) {
            is JsonNull -> ""
            is JsonPrimitive -> v.content
            else -> v.toString()
        }
        val flat = raw.replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n")
        if (flat.length <= MAX_VALUE_CHARS) return flat
        var cut = MAX_VALUE_CHARS
        if (flat[cut - 1].isHighSurrogate()) cut--
        return flat.substring(0, cut) + "…"
    }
}
