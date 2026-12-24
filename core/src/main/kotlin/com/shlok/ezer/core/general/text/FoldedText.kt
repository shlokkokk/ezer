package com.shlok.ezer.core.general.text

import java.text.Normalizer
import java.util.Locale

/** Text as search compares it: small letters, without accents. [at] leads back to the place in the original. */
class FoldedText private constructor(val text: String, private val places: IntArray, private val end: Int) {
    /** Where in the original the folded character [index] comes from. */
    fun at(index: Int): Int = if (index < places.size) places[index] else end

    /** All places of [term], as ranges of the original. [term] has to be folded. */
    fun find(term: String): List<IntRange> {
        if (term.isEmpty()) return emptyList()
        val found = ArrayList<IntRange>()
        var from = text.indexOf(term)
        while (from >= 0) {
            found += at(from) until at(from + term.length)
            from = text.indexOf(term, from + term.length)
        }
        return found
    }

    companion object {
        fun of(original: String): FoldedText {
            val out = StringBuilder(original.length)
            var places = IntArray(original.length + 8)
            var i = 0
            while (i < original.length) {
                val cp = original.codePointAt(i)
                val size = Character.charCount(cp)
                val piece = if (cp < 0x80) Character.toLowerCase(cp).toChar().toString()
                else Normalizer.normalize(original.substring(i, i + size), Normalizer.Form.NFKD).lowercase(Locale.ROOT)
                for (c in piece) {
                    if (c in '\u0300'..'\u036F') continue
                    if (out.length == places.size) places = places.copyOf(places.size * 2)
                    places[out.length] = i
                    out.append(c)
                }
                i += size
            }
            return FoldedText(out.toString(), places.copyOf(out.length), original.length)
        }

        fun fold(text: String): String = of(text).text
    }
}
