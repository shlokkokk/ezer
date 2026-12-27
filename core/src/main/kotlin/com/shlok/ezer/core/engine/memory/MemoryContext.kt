package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.model.TokenEstimate

data class MemoryBlock(val message: String?, val usedIds: List<String>)

object MemoryContext {
    const val MAX_TOKENS = 800
    const val FULL_MAX_TOKENS = 4_000
    const val FULL_CAP_TOKENS = 32_000
    const val MAX_PINNED = 5
    const val MAX_RELEVANT = 8
    const val MAX_PROCEDURES = 3
    const val MIN_SCORE = 0.5
    const val INFERRED = "inferred"

    private const val INFERRED_MARK =
        " (your own earlier inference, saved at the user's request; the user did not say this)"
    private const val FACTS_HEADER =
        "Memories about the user (things the user told you; may be out of date; when they conflict with what the user says now, follow what they say now):"
    private const val PROCEDURES_HEADER =
        "Ways of doing things the user approved (when they conflict with what the user says now, follow what they say now):"

    enum class Mode { Relevant, Full, Auto }

    fun fullBudget(contextTokens: Int?): Int =
        ((contextTokens ?: 0) / 16).coerceIn(FULL_MAX_TOKENS, FULL_CAP_TOKENS)

    fun build(
        items: List<MemoryItem>,
        goal: String,
        lastUserTurn: String?,
        rewrite: (String) -> String = { it },
        mode: Mode = Mode.Relevant,
        contextTokens: Int? = null,
    ): MemoryBlock {
        val active = items.filter { it.status == MemoryStatus.active }
        if (active.isEmpty()) return MemoryBlock(null, emptyList())
        val budget = fullBudget(contextTokens)
        return when (mode) {
            Mode.Full -> buildFull(active, rewrite, budget)
            Mode.Auto -> {
                val orderedAll = ordered(active, emptyMap())
                val renderedAll = render(orderedAll, rewrite)
                if (renderedAll != null && TokenEstimate.of(renderedAll) <= budget) {
                    MemoryBlock(renderedAll, orderedAll.map { it.id })
                } else {
                    buildRelevant(active, goal, lastUserTurn.orEmpty(), rewrite)
                }
            }
            Mode.Relevant -> buildRelevant(active, goal, lastUserTurn.orEmpty(), rewrite)
        }
    }

    private fun buildFull(
        active: List<MemoryItem>,
        rewrite: (String) -> String,
        budget: Int,
    ): MemoryBlock {
        val sorted = ordered(active, emptyMap())
        val facts = sorted.filter { it.kind != MemoryKind.procedure }.toMutableList()
        val procedures = sorted.filter { it.kind == MemoryKind.procedure }.take(MAX_PROCEDURES).toMutableList()
        while (facts.isNotEmpty() || procedures.isNotEmpty()) {
            val combined = facts + procedures
            val msg = render(combined, rewrite) ?: return MemoryBlock(null, emptyList())
            if (TokenEstimate.of(msg) <= budget) {
                return MemoryBlock(msg, combined.map { it.id })
            }
            if (facts.isNotEmpty()) {
                facts.removeAt(facts.lastIndex)
            } else {
                procedures.removeAt(procedures.lastIndex)
            }
        }
        return MemoryBlock(null, emptyList())
    }

    private fun buildRelevant(
        active: List<MemoryItem>,
        goal: String,
        lastUserTurn: String?,
        rewrite: (String) -> String,
    ): MemoryBlock {
        val query = "$goal\n$lastUserTurn"
        val hits = MemoryIndex(active).search(query, active.size, includePending = false)
        val scores = hits.associate { it.first.id to it.second }

        val pinned = active.filter { it.pinned }
            .sortedWith(compareByDescending<MemoryItem> { scores[it.id] ?: 0.0 }.thenByDescending { it.updatedAt })
            .take(MAX_PINNED)
        val pinnedIds = pinned.map { it.id }.toSet()

        val keep = ArrayList<MemoryItem>()
        var procedureCount = 0
        for (item in pinned) {
            if (item.kind == MemoryKind.procedure) {
                if (procedureCount >= MAX_PROCEDURES) continue
                procedureCount++
            }
            keep.add(item)
        }

        var relevantCount = 0
        for ((item, score) in hits) {
            if (relevantCount >= MAX_RELEVANT) break
            if (item.id in pinnedIds) continue
            if (score < MIN_SCORE) continue
            if (item.kind == MemoryKind.procedure) {
                if (procedureCount >= MAX_PROCEDURES) continue
                procedureCount++
            }
            keep.add(item)
            relevantCount++
        }

        while (keep.isNotEmpty()) {
            val msg = render(keep, rewrite) ?: return MemoryBlock(null, emptyList())
            if (TokenEstimate.of(msg) <= MAX_TOKENS) {
                return MemoryBlock(msg, keep.map { it.id })
            }
            keep.removeAt(keep.lastIndex)
        }
        return MemoryBlock(null, emptyList())
    }

    private fun ordered(active: List<MemoryItem>, scores: Map<String, Double>): List<MemoryItem> =
        active.sortedWith(
            compareByDescending<MemoryItem> { it.pinned }
                .thenByDescending { scores[it.id] ?: 0.0 }
                .thenByDescending { it.updatedAt },
        )

    private fun render(items: List<MemoryItem>, rewrite: (String) -> String): String? {
        if (items.isEmpty()) return null
        val facts = items.filter { it.kind != MemoryKind.procedure }
        val procedures = items.filter { it.kind == MemoryKind.procedure }
        val sections = ArrayList<String>(2)
        if (facts.isNotEmpty()) {
            sections.add(formatSection(FACTS_HEADER, facts) { it.content })
        }
        if (procedures.isNotEmpty()) {
            sections.add(formatSection(PROCEDURES_HEADER, procedures) { rewrite(it.content) })
        }
        return sections.joinToString("\n\n")
    }

    private fun formatSection(header: String, rows: List<MemoryItem>, textOf: (MemoryItem) -> String): String =
        buildString {
            append(header)
            rows.forEachIndexed { index, item ->
                append('\n')
                append(index + 1)
                append(". ")
                append(textOf(item))
                if (item.source.type == INFERRED) {
                    append(INFERRED_MARK)
                }
            }
        }
}
