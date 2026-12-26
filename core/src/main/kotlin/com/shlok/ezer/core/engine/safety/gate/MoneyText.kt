package com.shlok.ezer.core.engine.safety.gate

/**
 * Currency and grouping helpers for money strings.
 * Uses linear-time scanning instead of backtracking regexes to avoid StackOverflowError (S21).
 */
object MoneyText {
    const val BEFORE: String = "(?:[¥\$€£₹]|(?<![A-Za-z])(?:Rs\\.?|INR|USD|EUR|GBP))"

    private val CURRENCY_BEFORE_RE = Regex("^([¥\$€£₹]|Rs\\.?|INR|USD|EUR|GBP)", RegexOption.IGNORE_CASE)
    private val CURRENCY_AFTER_RE = Regex("(usd|eur|gbp|inr|dollars?|rupees?|pounds?|euros?|yen)\\s*$", RegexOption.IGNORE_CASE)

    /**
     * Removes thousands/lakh grouping commas between digits in linear time (safe for huge inputs).
     */
    fun withoutGrouping(raw: String): String {
        if (',' !in raw) return raw
        val n = raw.length
        val sb = StringBuilder(n)
        var i = 0
        while (i < n) {
            val c = raw[i]
            if (c == ',' && i > 0 && raw[i - 1].isDigit() && i + 1 < n && raw[i + 1].isDigit()) {
                // Skip comma only when followed by 2 or 3 digits forming a grouping segment
                var j = i + 1
                while (j < n && raw[j].isDigit() && j - i <= 4) j++
                val segLen = j - (i + 1)
                if (segLen == 2 || segLen == 3) {
                    i++
                    continue
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    /**
     * Normalises a currency marker from [raw] to a canonical code (INR, USD, EUR, GBP, JPY), or null.
     */
    fun currency(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val before = CURRENCY_BEFORE_RE.find(t)?.groupValues?.get(1)
        if (before != null) return canonicalCurrency(before)
        val after = CURRENCY_AFTER_RE.find(t)?.groupValues?.get(1)
        if (after != null) return canonicalCurrency(after)
        for (ch in t) {
            when (ch) {
                '₹' -> return "INR"
                '$' -> return "USD"
                '€' -> return "EUR"
                '£' -> return "GBP"
                '¥' -> return "JPY"
            }
        }
        val lower = t.lowercase()
        return when {
            lower.contains("inr") || lower.contains("rupee") || Regex("\\brs\\b").containsMatchIn(lower) -> "INR"
            lower.contains("usd") || lower.contains("dollar") -> "USD"
            lower.contains("eur") || lower.contains("euro") -> "EUR"
            lower.contains("gbp") || lower.contains("pound") -> "GBP"
            lower.contains("yen") || lower.contains("jpy") -> "JPY"
            else -> null
        }
    }

    private fun canonicalCurrency(token: String): String? = when (token.lowercase().trimEnd('.')) {
        "₹", "rs", "inr", "rupee", "rupees" -> "INR"
        "$", "usd", "dollar", "dollars" -> "USD"
        "€", "eur", "euro", "euros" -> "EUR"
        "£", "gbp", "pound", "pounds" -> "GBP"
        "¥", "yen", "jpy" -> "JPY"
        else -> null
    }
}
