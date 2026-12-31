package com.shlok.ezer.core.engine.knowledge

object FrontMatter {
    fun parse(md: String): Pair<Map<String, Any>, String> {
        val normalized = md.removePrefix("\uFEFF").replace("\r\n", "\n")
        if (!normalized.startsWith("---\n")) return emptyMap<String, Any>() to normalized
        val lines = normalized.split('\n')
        var close = -1
        for (i in 1 until lines.size) {
            if (lines[i].trimEnd() == "---") {
                close = i
                break
            }
        }
        if (close < 0) return emptyMap<String, Any>() to normalized

        val map = LinkedHashMap<String, Any>()
        for (i in 1 until close) {
            val line = lines[i]
            val trimmedStart = line.trimStart()
            if (trimmedStart.isEmpty() || trimmedStart.startsWith("#")) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            val raw = line.substring(colon + 1).trim()
            map[key] = if (raw.startsWith("[") && raw.endsWith("]")) {
                parseList(raw.substring(1, raw.length - 1))
            } else {
                unquote(raw)
            }
        }
        val body = lines.subList(close + 1, lines.size).joinToString("\n").trim()
        return map to body
    }

    private fun parseList(inner: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        for (c in inner) {
            when {
                quote != null -> {
                    cur.append(c)
                    if (c == quote) quote = null
                }
                (c == '"' || c == '\'') && cur.isBlank() -> {
                    quote = c
                    cur.append(c)
                }
                c == ',' -> {
                    val item = unquote(cur.toString())
                    if (item.isNotEmpty()) out.add(item)
                    cur.setLength(0)
                }
                else -> cur.append(c)
            }
        }
        val last = unquote(cur.toString())
        if (last.isNotEmpty()) out.add(last)
        return out
    }

    private fun unquote(s: String): String {
        val t = s.trim()
        if (t.length >= 2 && ((t.first() == '"' && t.last() == '"') || (t.first() == '\'' && t.last() == '\''))) {
            return t.substring(1, t.length - 1)
        }
        return t
    }
}
