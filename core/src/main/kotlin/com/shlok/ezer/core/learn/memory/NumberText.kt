package com.shlok.ezer.core.learn.memory

import com.shlok.ezer.core.miniapp.PageValues
import java.text.Normalizer

internal object NumberText {
    private val SEPARATED = Regex("\\d(?:[\\s\\-.,]*\\d)+")
    private const val MIN_SEPARATED = 3

    
    fun collapse(s: String): String {
        val t = asciiDigits(Normalizer.normalize(s, Normalizer.Form.NFKC))
        return PageValues.replace(t, SEPARATED) { m ->
            val digits = m.value.filter(Char::isDigit)
            if (digits.length >= MIN_SEPARATED) digits else m.value
        }
    }

    
    private fun asciiDigits(s: String): String = buildString(s.length) {
        for (c in s) {
            append(if (Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER.toInt()) '0' + Character.digit(c, 10) else c)
        }
    }
}
