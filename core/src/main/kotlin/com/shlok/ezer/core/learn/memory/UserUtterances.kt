package com.shlok.ezer.core.learn.memory

import java.text.Normalizer

class UserUtterances {
    private val texts = mutableListOf<String>()
    
    private val earlier = mutableListOf<String>()
    
    private var previousConfirmation: String? = null

    @Synchronized fun add(text: String) {
        if (text.isNotBlank()) texts += text
    }

    @Synchronized fun addEarlier(text: String) {
        if (text.isNotBlank()) earlier += text
    }

    private fun said(): List<String> = texts + earlier

    
    val all: List<String> @Synchronized get() = texts.toList()

    /** What the user said before this task, in the same chat. */
    val before: List<String> @Synchronized get() = earlier.toList()

    
    @Synchronized fun addPreviousConfirmation(confirmation: String, proposal: String, proposalStatus: String) {
        previousConfirmation = null
        if (proposalStatus != "succeeded" && proposalStatus != "unverified") return
        if (!MemoryConfirmations.isProposal(proposal)) return
        val text = confirmation.trim()
        if (text.isEmpty() || MemoryConfirmations.negates(text) || !MemoryConfirmations.confirms(text)) return
        previousConfirmation = text
    }

    
    @Synchronized fun clear() {
        texts.clear()
        earlier.clear()
        previousConfirmation = null
    }

    
    @Synchronized fun unsupportedSpecifics(content: String, quote: String): List<String> =
        unsupportedSpecifics(content, quote, said())

    
    @Synchronized fun unsupportedEditSpecifics(content: String, quote: String, known: List<String>): List<String> =
        unsupportedSpecifics(content, quote, said() + known)

    
    @Synchronized fun unsupportedMemorySpecifics(content: String, quote: String): List<String> {
        val base = said()
        val sources = if (matches(quote, base)) base else base + listOfNotNull(previousConfirmation)
        return unsupportedSpecifics(content, quote, sources)
    }

    private fun unsupportedSpecifics(content: String, quote: String, sources: List<String>): List<String> {
        val c = comparable(content)
        val said = (sources + quote).map(::comparable)
        val specifics = QUOTED.findAll(c).map { it.groupValues[1] } + DIGITS.findAll(c).map { it.value } +
            LATIN.findAll(c).filter { isName(c, it) }.map { it.value }
        return specifics.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .filter { v -> said.none { it.contains(v, ignoreCase = true) } }.toList()
    }

    /** Names, brands and codes need the user's words; plain lowercase words and a capital that only opens a sentence do not. */
    private fun isName(text: String, m: MatchResult): Boolean {
        val w = m.value
        if (w.drop(1).any { it.isUpperCase() || it.isDigit() }) return true
        if (!w[0].isUpperCase()) return false
        val before = text.substring(0, m.range.first).trimEnd()
        val opensSentence = before.isEmpty() || before.last() in ".!?:"
        return !opensSentence || text.trim() == w
    }

    private fun comparable(s: String) = PERSON.replace(NumberText.collapse(s), "")

    

    
    @Synchronized fun contains(quote: String): Boolean = matches(quote, said())

    
    @Synchronized internal fun matchingCurrentMessages(quote: String): List<String> =
        matchingMessages(quote, texts).toList()

    
    @Synchronized internal fun quotedClauses(quote: String): List<List<String>> {
        val q = norm(quote)
        if (q.length < MIN_QUOTE) return emptyList()
        return said().map(::norm).mapNotNull { m ->
            val hits = generateSequence(m.indexOf(q)) { at -> m.indexOf(q, at + 1) }.takeWhile { it >= 0 }.toList()
            if (hits.isEmpty()) null
            else clauses(m).filter { c -> hits.any { at -> c.first < at + q.length && at <= c.last } }.map { m.substring(it.first, it.last + 1) }
        }
    }

    private fun clauses(m: String): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var start = 0
        for (end in CLAUSE_END.findAll(m)) {
            if (end.range.first > start) out += start until end.range.first
            start = end.range.last + 1
        }
        if (start < m.length) out += start until m.length
        return out
    }

    
    @Synchronized fun containsMemoryQuote(quote: String): Boolean =
        matches(quote, said() + listOfNotNull(previousConfirmation))

    private fun matches(quote: String, sources: List<String>): Boolean = matchingMessages(quote, sources).any()

    private fun matchingMessages(quote: String, sources: List<String>): Sequence<String> {
        val q = norm(quote)
        if (q.length < MIN_QUOTE) return emptySequence()
        return sources.asSequence().map(::norm).filter { it.contains(q) }
    }

    private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).trim().lowercase()

    private companion object {
        const val MIN_QUOTE = 2
        val CLAUSE_END = Regex("[,،;!?؟\\n]|\\.(?=\\s|$)")
        val QUOTED = Regex("[“\"]([^“”\"\n]+)[”\"]")
        val DIGITS = Regex("\\d+")
        val LATIN = Regex("[A-Za-z][A-Za-z0-9._-]{2,}")
        val PERSON = Regex("(?i)\\b(?:the user's|the user|user's|user|my|me|i)\\b")
    }
}
