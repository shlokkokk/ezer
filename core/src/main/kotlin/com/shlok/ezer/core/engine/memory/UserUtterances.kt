package com.shlok.ezer.core.engine.memory

import java.text.Normalizer

class UserUtterances {
    private val texts = ArrayList<String>()
    private val earlier = ArrayList<String>()
    private var previousConfirmation: String? = null

    @Synchronized
    fun add(text: String) {
        if (text.isNotBlank()) texts.add(text)
    }

    @Synchronized
    fun addEarlier(text: String) {
        if (text.isNotBlank()) earlier.add(text)
    }

    @Synchronized
    fun getAll(): List<String> = texts.toList()

    @Synchronized
    fun getBefore(): List<String> = earlier.toList()

    @get:JvmName("allList")
    val all: List<String> get() = getAll()
    @get:JvmName("beforeList")
    val before: List<String> get() = getBefore()

    @Synchronized
    fun addPreviousConfirmation(confirmation: String, proposal: String, proposalStatus: String) {
        previousConfirmation = null
        if (proposalStatus != "succeeded" && proposalStatus != "unverified") return
        val trimmed = confirmation.trim()
        if (trimmed.isEmpty()) return
        if (!MemoryConfirmations.isProposal(proposal)) return
        if (MemoryConfirmations.negates(trimmed)) return
        if (!MemoryConfirmations.confirms(trimmed)) return
        previousConfirmation = trimmed
    }

    @Synchronized
    fun clear() {
        texts.clear()
        earlier.clear()
        previousConfirmation = null
    }

    @Synchronized
    fun unsupportedSpecifics(content: String, quote: String): List<String> =
        unsupported(content, said() + quote)

    @Synchronized
    fun unsupportedEditSpecifics(content: String, quote: String, known: List<String>): List<String> =
        unsupported(content, said() + known)

    @Synchronized
    fun unsupportedMemorySpecifics(content: String, quote: String): List<String> {
        val sources = ArrayList<String>(said())
        val prev = previousConfirmation
        if (prev != null && !containsIn(said(), quote)) {
            sources.add(prev)
        }
        sources.add(quote)
        return unsupported(content, sources)
    }

    @Synchronized
    fun contains(quote: String): Boolean = containsIn(said(), quote)

    @Synchronized
    fun containsMemoryQuote(quote: String): Boolean {
        val sources = said() + listOfNotNull(previousConfirmation)
        return containsIn(sources, quote)
    }

    @Synchronized
    internal fun matchingCurrentMessages(quote: String): List<String> =
        matchingMessages(texts, quote)

    @Synchronized
    internal fun quotedClauses(quote: String): List<List<String>> {
        val target = norm(quote)
        if (target.length < MIN_QUOTE) return emptyList()
        val out = ArrayList<List<String>>()
        for (msg in texts) {
            if (!norm(msg).contains(target)) continue
            val clauses = CLAUSE_END.split(msg).map { it.trim() }.filter { it.isNotEmpty() }
            val matched = clauses.filter { norm(it).contains(target) || target.contains(norm(it)) }
            if (matched.isNotEmpty()) out.add(matched)
        }
        return out
    }

    private fun said(): List<String> = earlier + texts

    private fun matchingMessages(sources: List<String>, quote: String): List<String> {
        val target = norm(quote)
        if (target.length < MIN_QUOTE) return emptyList()
        return sources.filter { norm(it).contains(target) }
    }

    private fun containsIn(sources: List<String>, quote: String): Boolean {
        val target = norm(quote)
        if (target.length < MIN_QUOTE) return false
        return sources.any { norm(it).contains(target) }
    }

    private fun unsupported(content: String, sources: List<String>): List<String> {
        val cleaned = comparable(content)
        val haystacks = sources.map { comparable(it).lowercase() }
        val specifics = LinkedHashSet<String>()
        for (m in QUOTED.findAll(cleaned)) {
            val v = m.groupValues[1].trim()
            if (v.isNotEmpty()) specifics.add(v)
        }
        for (m in DIGITS.findAll(cleaned)) {
            val v = m.value.trim()
            if (v.isNotEmpty()) specifics.add(v)
        }
        for (m in LATIN.findAll(cleaned)) {
            if (isName(cleaned, m)) {
                val v = m.value.trim()
                if (v.isNotEmpty()) specifics.add(v)
            }
        }
        return specifics.filter { item ->
            val needle = item.lowercase()
            haystacks.none { it.contains(needle) }
        }
    }

    private fun isName(text: String, m: MatchResult): Boolean {
        val w = m.value
        if (w.drop(1).any { it.isUpperCase() || it.isDigit() }) return true
        if (!w[0].isUpperCase()) return false
        val before = text.substring(0, m.range.first).trimEnd()
        val opensSentence = before.isEmpty() || before.last() in ".!?:"
        return !opensSentence || text.trim() == w
    }

    private fun comparable(s: String): String =
        PERSON.replace(NumberText.collapse(s), "")

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).trim().lowercase()

    companion object {
        const val MIN_QUOTE = 2
        private val CLAUSE_END = Regex("[,،;!?؟\\n]|\\.(?=\\s|$)")
        private val QUOTED = Regex("[“\"]([^“”\"\\n]+)[”\"]")
        private val DIGITS = Regex("\\d+")
        private val LATIN = Regex("[A-Za-z][A-Za-z0-9._-]{2,}")
        private val PERSON = Regex("(?i)\\b(?:the user's|the user|user's|user|my|me|i)\\b")
    }
}
