package com.shlok.ezer.core.engine.model

/** Small models can get stuck and write the same bit over and over until their limit ("-in-in-in-in"). */
object EndlessText {
    private const val TIMES = 30
    private const val LONG = 90
    private const val LONGEST_BIT = 60
    private val SENTENCE = Regex("""[.!?\u3002\uff01\uff1f\u0964](?=\s|$)|\n""")

    /** What was said before [text] got stuck, which may be nothing. Null when it is not stuck. */
    fun before(text: String): String? {
        for (bit in 2..minOf(LONGEST_BIT, text.length / TIMES)) {
            var from = text.length
            while (from > bit && text[from - 1] == text[from - 1 - bit]) from--
            from -= bit
            val length = text.length - from
            // Dividers, tables and fillers repeat signs or one single letter.
            val said = text.substring(from, from + bit)
            if (length < LONG || length < bit * TIMES || said.none(Char::isLetter) || said.toSet().size < 2) continue
            val whole = text.substring(0, from)
            return whole.substring(0, SENTENCE.findAll(whole).lastOrNull()?.let { it.range.last + 1 } ?: 0).trimEnd()
        }
        return null
    }
}
