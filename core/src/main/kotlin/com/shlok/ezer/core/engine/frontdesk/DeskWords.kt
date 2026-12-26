package com.shlok.ezer.core.engine.frontdesk

import java.util.Locale

interface DeskWords {
    fun said(fragment: String): String?
    fun saidNow(fragment: String): String?

    companion object {
        const val MIN_SHARED: Double = 0.6

        val None: DeskWords = object : DeskWords {
            override fun said(fragment: String): String? = null
            override fun saidNow(fragment: String): String? = null
        }

        private val NUMBER_WORDS = mapOf(
            "zero" to "0",
            "one" to "1",
            "two" to "2",
            "three" to "3",
            "four" to "4",
            "five" to "5",
            "six" to "6",
            "seven" to "7",
            "eight" to "8",
            "nine" to "9",
            "ten" to "10",
            "eleven" to "11",
            "twelve" to "12",
        )

        private val WORD_TOKEN = Regex("""[a-z]+""")
        private val NON_ALNUM = Regex("""[^\p{L}\p{N}]+""")

        fun normalize(text: String): String {
            val lower = text.lowercase(Locale.ROOT)
            val replaced = WORD_TOKEN.replace(lower) { match ->
                NUMBER_WORDS[match.value] ?: match.value
            }
            return NON_ALNUM.replace(replaced, "")
        }

        /**
         * Matches when normalized [fragment] is a substring of normalized [sentence],
         * or at least [MIN_SHARED] of fragment bigrams match sentence bigrams (multiset count
         * so repeated bigrams in the fragment cannot be satisfied by a single occurrence).
         */
        fun matches(sentence: String, fragment: String): Boolean {
            val frag = normalize(fragment)
            val sent = normalize(sentence)
            if (frag.isEmpty() || sent.isEmpty()) return false
            if (frag in sent) return true
            if (frag.length < 2 || sent.length < 2) return false
            val sentCounts = HashMap<String, Int>(sent.length)
            for (i in 0 until sent.length - 1) {
                val bg = sent.substring(i, i + 2)
                sentCounts[bg] = (sentCounts[bg] ?: 0) + 1
            }
            val total = frag.length - 1
            var shared = 0
            for (i in 0 until total) {
                val bg = frag.substring(i, i + 2)
                val avail = sentCounts[bg] ?: 0
                if (avail > 0) {
                    shared++
                    sentCounts[bg] = avail - 1
                }
            }
            return shared.toDouble() / total.toDouble() >= MIN_SHARED
        }
    }
}
