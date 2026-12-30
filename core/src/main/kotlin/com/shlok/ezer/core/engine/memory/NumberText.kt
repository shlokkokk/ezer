package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.engine.miniapp.PageValues
import java.text.Normalizer

internal object NumberText {
    private val SEPARATED = Regex("\\d(?:[\\s\\-.,]*\\d)+")
    private const val MIN_SEPARATED = 3

    fun collapse(s: String): String {
        val normalized = toAsciiDigits(Normalizer.normalize(s, Normalizer.Form.NFKC))
        return PageValues.replace(normalized, SEPARATED) { match ->
            val digits = match.value.filter { it in '0'..'9' }
            if (digits.length >= MIN_SEPARATED) digits else match.value
        }
    }

    private fun toAsciiDigits(text: String): String {
        var changed = false
        val out = StringBuilder(text.length)
        for (c in text) {
            val digit = Character.getNumericValue(c)
            if (c.isDigit() && c !in '0'..'9' && digit in 0..9) {
                out.append(('0' + digit))
                changed = true
            } else {
                out.append(c)
            }
        }
        return if (changed) out.toString() else text
    }
}
