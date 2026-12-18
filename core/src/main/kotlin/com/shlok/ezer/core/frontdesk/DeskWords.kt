package com.shlok.ezer.core.frontdesk

interface DeskWords {
    
    fun said(fragment: String): String?

    
    fun saidNow(fragment: String): String?

    companion object {
        
        val None: DeskWords = object : DeskWords {
            override fun said(fragment: String): String? = null
            override fun saidNow(fragment: String): String? = null
        }

        
        const val MIN_SHARED = 0.6

        
        fun matches(sentence: String, fragment: String): Boolean {
            val f = normalize(fragment)
            val s = normalize(sentence)
            if (f.isEmpty() || s.isEmpty()) return false
            if (f in s) return true
            if (f.length < 2 || s.length < 2) return false
            val grams = s.windowed(2).toHashSet()
            val asked = f.windowed(2)
            return asked.count { it in grams } >= asked.size * MIN_SHARED
        }

        
        fun normalize(text: String): String {
            val out = StringBuilder(text.length)
            val digits = NUMBER_WORD.replace(text.lowercase()) { NUMBERS.indexOf(it.value).toString() }
            for (c in digits) {
                when {
                    c.isDigit() -> out.append('0' + c.digitToInt())
                    c.isLetterOrDigit() -> out.append(c)
                }
            }
            return out.toString()
        }

        private val NUMBERS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
        private val NUMBER_WORD = Regex(NUMBERS.joinToString("|", "\\b(?:", ")\\b"))
    }
}
