package com.shlok.ezer.core.engine.agent

/**
 * Detects clear script-level language mismatches between the user's prompt
 * and the model's final answer.
 */
object ReplyLanguage {
    const val MIN_USER_UNITS = 3
    const val MIN_ANSWER_UNITS = 20
    const val MISMATCH_SHARE = 0.6
    const val NAME_UNITS = 6
    const val KANA_SHARE = 0.1

    enum class Script {
        Latin,
        Han,
        Japanese,
        Hangul,
        Cyrillic,
        Arabic,
        Devanagari,
    }

    data class Mismatch(val expected: Script, val actual: Script, val actualShare: Double)

    fun mismatch(userText: String, answerText: String): Mismatch? {
        val userCounts = countScripts(userText)
        val userTotal = userCounts.values.sum()
        if (userTotal < MIN_USER_UNITS) return null
        val expected = dominantScript(userCounts, userTotal) ?: return null

        val answerCounts = countScripts(answerText)
        val answerTotal = answerCounts.values.sum()
        if (answerTotal < MIN_ANSWER_UNITS) return null
        val actual = dominantScript(answerCounts, answerTotal) ?: return null
        if (expected == actual) return null

        // Allow Han characters inside Japanese or vice versa when kana is low
        if (expected == Script.Han && actual == Script.Japanese) return null
        if (expected == Script.Japanese && actual == Script.Han) return null

        val share = effectiveCount(answerCounts, actual).toDouble() / answerTotal.toDouble()
        if (share < MISMATCH_SHARE) return null
        return Mismatch(expected, actual, share)
    }

    private fun dominantScript(counts: Map<Script, Int>, total: Int): Script? {
        if (total <= 0) return null
        val kana = counts[Script.Japanese] ?: 0
        val han = counts[Script.Han] ?: 0
        if (kana > 0 && kana.toDouble() / total >= KANA_SHARE && (kana + han).toDouble() / total >= MISMATCH_SHARE) {
            return Script.Japanese
        }
        return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key
    }

    private fun effectiveCount(counts: Map<Script, Int>, script: Script): Int =
        if (script == Script.Japanese) (counts[Script.Japanese] ?: 0) + (counts[Script.Han] ?: 0) else (counts[script] ?: 0)

    private fun countScripts(text: String): Map<Script, Int> {
        val counts = mutableMapOf<Script, Int>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val script = when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.LATIN -> Script.Latin
                Character.UnicodeScript.HAN -> Script.Han
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> Script.Japanese
                Character.UnicodeScript.HANGUL -> Script.Hangul
                Character.UnicodeScript.CYRILLIC -> Script.Cyrillic
                Character.UnicodeScript.ARABIC -> Script.Arabic
                Character.UnicodeScript.DEVANAGARI -> Script.Devanagari
                else -> null
            }
            if (script != null) {
                counts[script] = (counts[script] ?: 0) + 1
            }
            i += Character.charCount(cp)
        }
        return counts
    }
}
