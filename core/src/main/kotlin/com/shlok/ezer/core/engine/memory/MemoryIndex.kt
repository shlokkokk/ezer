package com.shlok.ezer.core.engine.memory

import kotlin.math.ln

object Tokenize {
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}&&[^\\p{IsHan}]]+")

    fun terms(text: String, withUnigrams: Boolean = false): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            if (isHan(text[i])) {
                val start = i
                while (i < text.length && isHan(text[i])) i++
                val run = text.substring(start, i)
                if (run.length == 1) {
                    out.add(run)
                } else {
                    for (j in 0 until run.length - 1) {
                        out.add(run.substring(j, j + 2))
                    }
                    if (withUnigrams) {
                        for (c in run) out.add(c.toString())
                    }
                }
            } else {
                val start = i
                while (i < text.length && !isHan(text[i])) i++
                val segment = text.substring(start, i)
                for (m in WORD.findAll(segment)) {
                    out.add(m.value.lowercase())
                }
            }
        }
        return out
    }

    internal fun isHan(c: Char): Boolean =
        Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN

    internal fun isUnigram(term: String): Boolean =
        term.length == 1 && isHan(term[0])
}

class MemoryIndex(private val items: List<MemoryItem>) {
    private class Doc(
        val item: MemoryItem,
        val tf: Map<String, Int>,
        val keywordTerms: Set<String>,
        /** Each keyword as written, with its terms. */
        val keywords: List<Pair<String, List<String>>>,
        val length: Int,
    )

    private val docs: List<Doc> = items.map { item ->
        val counts = HashMap<String, Int>()
        var len = 0
        for (t in Tokenize.terms(item.content, withUnigrams = false)) {
            counts[t] = (counts[t] ?: 0) + 1
            len++
        }
        val keywords = item.keywords.map { it.lowercase() to Tokenize.terms(it.lowercase(), withUnigrams = false) }
        for (t in keywords.flatMap { it.second }) {
            counts[t] = (counts[t] ?: 0) + KEYWORD_TF
            len += KEYWORD_TF
        }
        Doc(item, counts, keywords.flatMapTo(HashSet()) { it.second }, keywords, len)
    }

    fun search(query: String, limit: Int, includePending: Boolean = false): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = false)

    fun lookup(query: String, limit: Int, includePending: Boolean = false): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = true)

    private fun rank(
        query: String,
        limit: Int,
        includePending: Boolean,
        literal: Boolean,
    ): List<Pair<MemoryItem, Double>> {
        if (limit <= 0) return emptyList()
        val eligible = if (includePending) docs else docs.filter { it.item.status == MemoryStatus.active }
        if (eligible.isEmpty()) return emptyList()

        val qTerms = Tokenize.terms(query, withUnigrams = true).filterNot { it in STOP_TERMS }.distinct()
        val asked = query.lowercase()
        val words = asked.trim().split(SPACE).filter { it.isNotEmpty() }
        if (qTerms.isEmpty() && (!literal || words.isEmpty())) return emptyList()

        val df = HashMap<String, Int>()
        var totalLen = 0L
        for (doc in eligible) {
            totalLen += doc.length
            for (term in qTerms) {
                if (term in doc.tf) df[term] = (df[term] ?: 0) + 1
            }
        }
        val corpus = maxOf(eligible.size, MIN_CORPUS)
        val avgLen = (totalLen.toDouble() / eligible.size).coerceAtLeast(1.0)

        val scored = ArrayList<Pair<MemoryItem, Double>>()
        for (doc in eligible) {
            val matched = qTerms.filter { it in doc.tf }
            val contains = literal && words.isNotEmpty() && words.all { w ->
                doc.item.content.contains(w, ignoreCase = true) ||
                    doc.item.keywords.any { it.contains(w, ignoreCase = true) }
            }
            // The whole keyword, not one word of it: "new" is no reason to bring up New York.
            val keywordHit = doc.keywords.any { (keyword, terms) -> keyword in asked || terms.isNotEmpty() && qTerms.containsAll(terms) }
            val nonUnigram = matched.filterNot { Tokenize.isUnigram(it) }
            val singleRareKeyword = nonUnigram.size == 1 &&
                (df[nonUnigram[0]] ?: 0) == 1 &&
                nonUnigram[0] in doc.keywordTerms
            val relevant = contains ||
                (matched.isNotEmpty() && (keywordHit || nonUnigram.size >= 2 || singleRareKeyword))
            if (!relevant) continue

            var score = 0.0
            for (term in matched) {
                val freq = doc.tf[term] ?: continue
                val d = df[term] ?: continue
                val idf = ln(1.0 + (corpus - d + 0.5) / (d + 0.5))
                score += idf * freq * (K1 + 1.0) / (freq + K1 * (1.0 - B + B * doc.length / avgLen))
            }
            scored.add(doc.item to score)
        }
        return scored.sortedByDescending { it.second }.take(limit)
    }

    companion object {
        const val K1 = 1.2
        const val B = 0.75
        const val KEYWORD_TF = 2
        const val MIN_CORPUS = 50
        private val SPACE = Regex("[\\s\\u3000\\u00A0]+")
        private val STOP_TERMS = setOf(
            "please", "help", "me", "my", "the", "this", "that", "can", "user",
            "for", "today", "now", "what", "how", "we", "some", "look", "and", "with", "to",
        )
    }
}
