package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.engine.run.record.Redactor
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate

object SensitiveFilter {
    private const val KEYWORDS =
        "(?<![A-Za-z])(?:payment password|password|passcode|passwd|cvv|cvc|verification code|security code|security question|one-time code)(?![A-Za-z])"
    private const val DIGIT_KEYWORDS = "(?<![A-Za-z])(?:pin|otp)(?![A-Za-z])"
    private const val GAP = "[\\s:=,]{0,4}(?:(?:is|was|are)\\s+)?"
    private const val OWNER = "\\s*(?:is|was|are)\\s+(?:my|the user's)?\\s*"
    private const val WITH_DIGIT = "(?=[A-Za-z]*[0-9])[A-Za-z0-9]{4,}"
    private const val OPEN_QUOTE = "[\"'\\u201C\\u2018]"
    private const val CLOSE_QUOTE = "[\"'\\u201D\\u2019]"
    private const val SYMBOL = "[!#-&(-/:-@\\[-`{-~]"
    private const val SYMBOL_SECRET =
        "(?=(?:$SYMBOL*[A-Za-z0-9]){4})(?=[A-Za-z0-9$SYMBOL]*[A-Za-z])[A-Za-z0-9](?=[A-Za-z0-9]*$SYMBOL)"

    private val KEYWORD_RULES = listOf(
        "(?:$KEYWORDS)$GAP$WITH_DIGIT",
        "(?:$KEYWORDS)\\s*[:=]\\s*[A-Za-z0-9]{4,}",
        "(?<![A-Za-z0-9])$WITH_DIGIT$OWNER(?:$KEYWORDS)",
        "$DIGIT_KEYWORDS$GAP[0-9]{4,}",
        "(?<![A-Za-z0-9])[0-9]{4,}$OWNER$DIGIT_KEYWORDS",
        "(?:$KEYWORDS)$GAP$OPEN_QUOTE[A-Za-z0-9]{4,}",
        "(?<![A-Za-z0-9])[A-Za-z0-9]{4,}$CLOSE_QUOTE$OWNER(?:$KEYWORDS)",
        "(?:$KEYWORDS)$GAP$OPEN_QUOTE?$SYMBOL_SECRET",
        "(?<![A-Za-z0-9])(?=(?:$SYMBOL*[A-Za-z0-9]){4})(?=[A-Za-z0-9$SYMBOL]*[A-Za-z])[A-Za-z0-9](?:[A-Za-z0-9]*$SYMBOL)+[A-Za-z0-9$SYMBOL]*$CLOSE_QUOTE?$OWNER(?:$KEYWORDS)",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    private val ID_NUMBER = Regex("(?<![0-9])[1-9][0-9]{16}[0-9Xx](?![0-9A-Za-z])")
    private val CARD_LIKE = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){12,18}(?![0-9])")
    private val ZERO_WIDTH = Regex("[\\u200B\\u200C\\u200D\\uFEFF]")
    private val SPACED_DIGITS = Regex("(?<=[0-9])\\s+(?=[0-9])")
    private val ID_WEIGHTS = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    private const val ID_CHECK = "10X98765432"

    fun hit(text: String): String? {
        val t = ZERO_WIDTH.replace(Normalizer.normalize(text, Normalizer.Form.NFKC), "")
        val joined = SPACED_DIGITS.replace(t, "")
        if (Redactor.text(t) != t) return "api_key"
        if (ID_NUMBER.findAll(t).any { validIdNumber(it.value) } ||
            ID_NUMBER.findAll(joined).any { validIdNumber(it.value) }
        ) {
            return "id_number"
        }
        if (CARD_LIKE.findAll(t).any { luhn(it.value) } ||
            CARD_LIKE.findAll(joined).any { luhn(it.value) }
        ) {
            return "card_number"
        }
        if (KEYWORD_RULES.any { it.containsMatchIn(t) || it.containsMatchIn(joined) }) {
            return "password"
        }
        return null
    }

    private fun validIdNumber(id: String): Boolean {
        val year = id.substring(6, 10).toIntOrNull() ?: return false
        val month = id.substring(10, 12).toIntOrNull() ?: return false
        val day = id.substring(12, 14).toIntOrNull() ?: return false
        val birth = try {
            LocalDate.of(year, month, day)
        } catch (_: DateTimeException) {
            return false
        }
        if (birth.year < 1900) return false
        var sum = 0
        for (i in 0 until 17) {
            sum += (id[i] - '0') * ID_WEIGHTS[i]
        }
        return ID_CHECK[sum % 11] == id[17].uppercaseChar()
    }

    private fun luhn(raw: String): Boolean {
        val digits = raw.filter { it in '0'..'9' }
        if (digits.length !in 13..19) return false
        var sum = 0
        var dbl = false
        for (i in digits.length - 1 downTo 0) {
            var d = digits[i] - '0'
            if (dbl) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            dbl = !dbl
        }
        return sum % 10 == 0
    }
}
