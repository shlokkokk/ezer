package com.shlok.ezer.core.engine.frontdesk

/** Checks that the words a model passes on are really the user's. Each returns the user's own sentence, or null. */
interface DeskWords {
    /** Said at any time in this conversation. */
    fun said(fragment: String): String?

    /** Said in what the user said last. */
    fun saidNow(fragment: String): String?

    companion object {
        val None: DeskWords = object : DeskWords {
            override fun said(fragment: String): String? = null
            override fun saidNow(fragment: String): String? = null
        }

        /** So much of the words has to be in the sentence. Speech recognition and models both change a letter here and there. */
        const val MIN_SHARED = 0.6

        fun matches(sentence: String, fragment: String): Boolean {
            val asked = normalize(fragment)
            val given = normalize(sentence)
            if (asked.isEmpty() || given.isEmpty()) return false
            if (asked in given) return true
            if (asked.length == 1) return false
            // Each pair of letters in the sentence counts for one pair in the words.
            val pairs = given.windowed(2).groupingBy { it }.eachCount().toMutableMap()
            val wanted = asked.windowed(2)
            val shared = wanted.count { pair -> (pairs[pair] ?: 0).also { pairs[pair] = it - 1 } > 0 }
            return shared >= wanted.size * MIN_SHARED
        }

        private val NUMBERS = "zero one two three four five six seven eight nine ten eleven twelve".split(' ')
        private val NUMBER = Regex(NUMBERS.joinToString("|", "\\b(?:", ")\\b"))

        /** Only letters and digits. "Three" and "3" are the same, in any script. */
        fun normalize(text: String): String = text.lowercase().replace(NUMBER) { "${NUMBERS.indexOf(it.value)}" }
            .filter(Char::isLetterOrDigit).map { if (it.isDigit()) it.digitToInt().digitToChar() else it }.joinToString("")
    }
}
