package com.shlok.ezer.core.safety.gate

import java.text.Normalizer

/** Reads a label the way a person sees it: wide letters, invisible characters and letters of another script in the middle of a word do not hide what it says. */
internal object LabelText {
    private val INVISIBLE = Regex("[\\p{Cf}\\p{Mn}&&[^\\u094D\\u09CD]]")
    private val WORD = Regex("[\\p{L}\\p{M}]+")

    /** Letters that look like a Latin one. Only used inside a word that has Latin letters too, so that real words of other languages stay. */
    private val LOOK_ALIKE = mapOf(
        'а' to 'a', 'с' to 'c', 'ԁ' to 'd', 'е' to 'e', 'һ' to 'h', 'і' to 'i', 'ј' to 'j', 'к' to 'k', 'ӏ' to 'l', 'м' to 'm', 'о' to 'o', 'р' to 'p',
        'ԛ' to 'q', 'ѕ' to 's', 'т' to 't', 'у' to 'y', 'ү' to 'y', 'х' to 'x', 'ԝ' to 'w', 'в' to 'b', 'н' to 'h',
        'α' to 'a', 'ε' to 'e', 'ι' to 'i', 'κ' to 'k', 'ν' to 'v', 'ο' to 'o', 'ρ' to 'p', 'τ' to 't', 'υ' to 'u', 'χ' to 'x', 'β' to 'b', 'η' to 'n',
        'ɑ' to 'a', 'ı' to 'i', 'ɡ' to 'g', 'ɩ' to 'i', 'ʏ' to 'y', 'ᴀ' to 'a', 'ᴘ' to 'p',
    )

    fun plain(label: String): String {
        if (label.all { it.code in 32..126 }) return label
        val t = INVISIBLE.replace(Normalizer.normalize(label, Normalizer.Form.NFKC), "")
        return WORD.replace(t) { m ->
            val word = m.value
            if (word.none { it in 'a'..'z' || it in 'A'..'Z' }) word
            else word.map { c -> LOOK_ALIKE[c] ?: LOOK_ALIKE[c.lowercaseChar()]?.uppercaseChar() ?: c }.joinToString("")
        }
    }
}
