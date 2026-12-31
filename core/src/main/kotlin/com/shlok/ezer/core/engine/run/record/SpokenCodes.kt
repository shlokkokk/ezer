package com.shlok.ezer.core.engine.run.record

/** Login codes in what was read from a screen: four to eight digits close to a word such as "code". Prices, dates and measures stay. */
internal object SpokenCodes {
    private val WORDS = Regex("""\b(?:code|otp|passcode|pin|2fa|verification|verify|sms|password)\b""", RegexOption.IGNORE_CASE)
    private val MONTH_BEFORE = Regex(
        """\b(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?),? $""",
        RegexOption.IGNORE_CASE,
    )
    private const val LONGEST_MONTH = 12
    private const val MONEY = "¥$€£₹"
    private val MEASURE_BEHIND = Regex(
        """\s*(?:[℃°%‰¥$€£₹]|(?:km|kg|mb|gb|kb|ms|cm|mm|mah|rmb|usd|cny|eur|gbp|inr|min|mins|minutes|hours|hrs|sec|secs|seconds|days|months|years|times|people|items|meters|miles|lbs|g)\b)""",
        RegexOption.IGNORE_CASE,
    )
    private const val NEAR = 25

    fun hide(text: String, mask: String): String {
        val words = WORDS.findAll(text).map { it.range }.toList()
        if (words.isEmpty()) return text
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            if (text[at] !in '0'..'9') { out.append(text[at++]); continue }
            val end = if (startsCode(text, at)) codeEnd(text, at) else -1
            if (end < 0) {
                while (at < text.length && text[at] in '0'..'9') out.append(text[at++])
                continue
            }
            val near = words.any { word -> at - word.last in 1..NEAR || word.first - (end - 1) in 1..NEAR }
            if (near) out.append(mask) else out.append(text, at, end)
            at = end
        }
        return out.toString()
    }

    private fun startsCode(text: String, at: Int): Boolean {
        val before = text.getOrNull(at - 1) ?: return true
        val twoBefore = text.getOrNull(at - 2)
        return when {
            before in '0'..'9' || before == '.' || before in MONEY -> false
            before == ',' -> twoBefore == null || twoBefore !in '0'..'9'
            before == ' ' -> (twoBefore == null || twoBefore !in MONEY) && !MONTH_BEFORE.containsMatchIn(text.substring((at - LONGEST_MONTH).coerceAtLeast(0), at))
            else -> true
        }
    }

    /** The longest code from [start], where digits may stand in groups: "482 913". Behind it nothing may say that it is a price or a measure. */
    private fun codeEnd(text: String, start: Int): Int {
        var digits = 0
        var at = start
        var end = -1
        while (true) {
            while (at < text.length && text[at] in '0'..'9') { digits++; at++ }
            if (digits > 8) return end
            if (digits >= 4 && !partOfNumber(text, at) && MEASURE_BEHIND.matchAt(text, at) == null) end = at
            val more = at + 1 < text.length && (text[at] == ' ' || text[at] == '-') && text[at + 1] in '0'..'9'
            if (!more) return end
            at++
        }
    }

    private fun partOfNumber(text: String, at: Int): Boolean {
        fun digit(i: Int) = i < text.length && text[i] in '0'..'9'
        return when (text.getOrNull(at)) {
            '.' -> digit(at + 1)
            ',' -> digit(at + 1) && digit(at + 2) && digit(at + 3) && !digit(at + 4)
            else -> false
        }
    }
}
