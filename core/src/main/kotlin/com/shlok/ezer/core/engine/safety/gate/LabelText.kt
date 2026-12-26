package com.shlok.ezer.core.engine.safety.gate

import java.text.Normalizer

/**
 * Normalises button and screen labels before matching:
 * strips invisible/zero-width/soft-hyphen/bidi characters, folds fullwidth forms via NFKC,
 * maps common Cyrillic/Greek/Latin look-alike characters to ASCII, collapses whitespace,
 * and lowercases.
 */
object LabelText {
    private val INVISIBLE = Regex("[\\u00AD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5\\u180E\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\u3164\\uFEFF\\uFFA0]")
    private val SPACES = Regex("\\s+")
    private val SPACED_LETTERS = Regex("\\b([a-z]) (?:([a-z]) ){1,12}([a-z])\\b")

    private val CONFUSABLES = mapOf(
        // Cyrillic look-alikes
        '\u0410' to 'a', '\u0430' to 'a',
        '\u0412' to 'b', '\u0432' to 'b',
        '\u0421' to 'c', '\u0441' to 'c',
        '\u0415' to 'e', '\u0435' to 'e',
        '\u041D' to 'h', '\u043D' to 'h',
        '\u0406' to 'i', '\u0456' to 'i',
        '\u0408' to 'j', '\u0458' to 'j',
        '\u041A' to 'k', '\u043A' to 'k',
        '\u041C' to 'm', '\u043C' to 'm',
        '\u041E' to 'o', '\u043E' to 'o',
        '\u0420' to 'p', '\u0440' to 'p',
        '\u0405' to 's', '\u0455' to 's',
        '\u0422' to 't', '\u0442' to 't',
        '\u0423' to 'y', '\u0443' to 'y',
        '\u0425' to 'x', '\u0445' to 'x',
        '\u0411' to '6',
        // Greek look-alikes
        '\u0391' to 'a', '\u03B1' to 'a',
        '\u0392' to 'b', '\u03B2' to 'b',
        '\u0395' to 'e', '\u03B5' to 'e',
        '\u0397' to 'h',
        '\u0399' to 'i', '\u03B9' to 'i',
        '\u039A' to 'k', '\u03BA' to 'k',
        '\u039C' to 'm',
        '\u039D' to 'n',
        '\u039F' to 'o', '\u03BF' to 'o',
        '\u03A1' to 'p', '\u03C1' to 'p',
        '\u03A4' to 't',
        '\u03A5' to 'y',
        '\u03A7' to 'x', '\u03C7' to 'x',
        // Latin extended look-alikes
        '\u0251' to 'a', // latin small letter alpha
        '\u0261' to 'g',
        '\u0131' to 'i', // dotless i
        '\u0237' to 'j',
        '\u017F' to 's', // long s
        '\u1D00' to 'a',
        '\u1D04' to 'c',
        '\u1D07' to 'e',
        '\u1D0F' to 'o',
        '\u1D18' to 'p',
        '\u1D1B' to 't',
        '\u1D20' to 'v',
        '\u1D21' to 'w',
        '\u04CF' to 'l',
        '\u217C' to 'l',
        '\u2160' to 'i',
        '\u2164' to 'v',
        '\u2169' to 'x',
    )

    fun plain(raw: String): String {
        if (raw.isEmpty()) return ""
        val stripped = INVISIBLE.replace(raw, "")
        val normalized = Normalizer.normalize(stripped, Normalizer.Form.NFKC)
        val tokens = SPACES.replace(normalized, " ").trim().split(' ')
        val out = tokens.joinToString(" ") { foldToken(it) }
        val hasLatin = out.any { it in 'a'..'z' }
        return if (hasLatin && out.length <= 40) collapseSpaced(out) else out
    }

    /**
     * Folds confusable letters inside a token when it mixes scripts with Latin OR when
     * every letter in the token is a known look-alike (e.g., pure-Cyrillic homoglyph "Рау" -> "pay"),
     * leaving genuine Cyrillic/Greek words (e.g., "Оплатить") unchanged.
     */
    private fun foldToken(token: String): String {
        if (token.isEmpty()) return token
        val letters = token.filter(Char::isLetter)
        val hasLatin = letters.any { it in 'A'..'Z' || it in 'a'..'z' }
        val allConfusableOrLatin = letters.isNotEmpty() && letters.all {
            it in 'A'..'Z' || it in 'a'..'z' || it in CONFUSABLES
        }
        val fold = hasLatin || allConfusableOrLatin
        val sb = StringBuilder(token.length)
        for (ch in token) {
            val mapped = if (fold || ch.code in 0x0250..0x02AF || ch.code in 0x1D00..0x1D7F) {
                CONFUSABLES[ch] ?: ch
            } else {
                ch
            }
            sb.append(mapped.lowercaseChar())
        }
        return sb.toString()
    }

    /**
     * Collapses single-letter spaced obfuscations like "p a y" -> "pay" or "p a y now" -> "pay now"
     * without disturbing real words.
     */
    private fun collapseSpaced(text: String): String {
        val parts = text.split(' ')
        if (parts.size < 3) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < parts.size) {
            var j = i
            while (j < parts.size && parts[j].length == 1 && parts[j][0] in 'a'..'z') j++
            if (j - i >= 3) {
                if (out.isNotEmpty()) out.append(' ')
                for (k in i until j) out.append(parts[k])
                i = j
            } else {
                if (out.isNotEmpty()) out.append(' ')
                out.append(parts[i])
                i++
            }
        }
        return out.toString()
    }

    /**
     * Maps Cyrillic/Greek/extended look-alikes unconditionally when checking mixed-script words.
     */
    internal fun foldMixedScript(text: String): String {
        val stripped = INVISIBLE.replace(text, "")
        val normalized = Normalizer.normalize(stripped, Normalizer.Form.NFKC)
        val sb = StringBuilder(normalized.length)
        for (ch in normalized) {
            sb.append((CONFUSABLES[ch] ?: ch).lowercaseChar())
        }
        return SPACES.replace(sb.toString(), " ").trim()
    }
}
