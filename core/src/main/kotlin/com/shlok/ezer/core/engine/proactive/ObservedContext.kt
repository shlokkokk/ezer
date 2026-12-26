package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.screen.observation.Untrusted

object ObservedContext {
    const val RUN_STATE = "notice_context"
    const val MAX_TOKENS = 600
    private const val CHARS_PER_TOKEN = 4
    private const val JOINED_CHARS = 240
    private val TAG = Regex("</?untrusted", RegexOption.IGNORE_CASE)

    class Earlier(
        val start: Long,
        val end: Long,
        val lines: List<String>,
        val leftOut: Int = 0,
    )

    class Person(
        val name: String,
        val group: Boolean,
        val relation: ContactRelation,
        val userSet: Boolean,
    )

    private class Section(
        val title: String,
        val lines: List<String>,
        val share: Int,
    )

    private fun neutralize(s: String): String = TAG.replace(s) { m ->
        if (m.value.startsWith("</")) "&lt;/untrusted" else "&lt;untrusted"
    }

    fun qualifiedTopic(t: ObservedTopic, qualifies: (String) -> Boolean): Boolean =
        t.established && t.evidence.keys.any(qualifies)

    fun render(
        today: List<String>,
        yesterday: List<String>,
        topics: List<ObservedTopic>,
        people: List<Person>,
        todayHeading: String = "Today",
        week: Earlier? = null,
        month: Earlier? = null,
        maxTokens: Int = MAX_TOKENS,
        topicsMax: Int = 8,
    ): String? {
        val budgetChars = maxTokens * CHARS_PER_TOKEN
        val topicAndPeopleLines = buildList {
            if (topics.isNotEmpty()) {
                val joined = NoticeFilter.cap(
                    topics.take(topicsMax).joinToString(", ") { neutralize(it.label) },
                    JOINED_CHARS,
                )
                add("Topics: $joined")
            }
            if (people.isNotEmpty()) {
                val joined = NoticeFilter.cap(
                    people.joinToString(", ") { p ->
                        val role = if (p.relation != ContactRelation.Unknown) " (${p.relation.wire})" else ""
                        val kind = if (p.group) " [group]" else ""
                        neutralize(p.name) + role + kind
                    },
                    JOINED_CHARS,
                )
                add("People: $joined")
            }
        }

        val sections = listOfNotNull(
            Section(todayHeading, today.map(::neutralize), 45).takeIf { it.lines.isNotEmpty() },
            Section("Yesterday", yesterday.map(::neutralize), 25).takeIf { it.lines.isNotEmpty() },
            Section("Observed", topicAndPeopleLines, 30).takeIf { it.lines.isNotEmpty() },
            week?.takeIf { it.lines.isNotEmpty() }?.let { Section("Last week", it.lines.map(::neutralize), 0) },
            month?.takeIf { it.lines.isNotEmpty() }?.let { Section("Last month", it.lines.map(::neutralize), 0) },
        )
        if (sections.isEmpty()) return null

        val chosen = sections.associate { it to mutableListOf<String>() }
        var used = Untrusted.OVERHEAD + 64

        // First pass: give each section with non-zero share at least one line if it fits.
        for (sec in sections) {
            if (sec.share <= 0) continue
            val line = "- ${sec.lines.first()}"
            val need = sec.title.length + line.length + 4
            if (used + need <= budgetChars) {
                chosen.getValue(sec).add(line)
                used += need
            }
        }

        // Second pass: add remaining lines greedily within section share budgets, then leftover.
        for (sec in sections) {
            if (sec.share <= 0) continue
            val secLimit = (budgetChars * sec.share) / 100
            var secUsed = chosen.getValue(sec).sumOf { it.length + 1 }
            for (raw in sec.lines.drop(1)) {
                val line = "- $raw"
                if (secUsed + line.length + 1 <= secLimit && used + line.length + 1 <= budgetChars) {
                    chosen.getValue(sec).add(line)
                    secUsed += line.length + 1
                    used += line.length + 1
                }
            }
        }

        // Third pass: fill leftover budget across all sections (including week/month).
        for (sec in sections) {
            val list = chosen.getValue(sec)
            val startIdx = list.size
            for (raw in sec.lines.drop(startIdx)) {
                val line = "- $raw"
                val headerOverhead = if (list.isEmpty()) sec.title.length + 3 else 0
                if (used + headerOverhead + line.length + 1 <= budgetChars) {
                    list.add(line)
                    used += headerOverhead + line.length + 1
                }
            }
        }

        val inner = buildString {
            for (sec in sections) {
                val lines = chosen.getValue(sec)
                if (lines.isEmpty()) continue
                if (isNotEmpty()) append('\n')
                append(sec.title).append(':')
                for (l in lines) append('\n').append(l)
            }
        }
        if (inner.isBlank()) return null
        return Untrusted.wrap(inner)
    }
}
