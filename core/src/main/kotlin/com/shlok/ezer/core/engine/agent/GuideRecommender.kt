package com.shlok.ezer.core.engine.agent

data class GuideEntry(
    val id: String,
    val name: String,
    val description: String,
    val kind: String = SKILL_KIND,
    val imported: Boolean = false,
) {
    val rank: Int
        get() = when {
            kind == SKILL_KIND -> 0
            kind == PERSONAL_KIND && !imported -> 1
            kind == PLUGIN_KIND -> 2
            else -> 3
        }

    companion object {
        const val SKILL_KIND = "skill"
        const val PERSONAL_KIND = "personal"
        const val PLUGIN_KIND = "plugin"
    }
}

object GuideRecommender {
    const val RECOMMEND_COUNT = 3
    const val INDEX_DESCRIPTION_CHARS = 200
    const val INDEX_DEFAULT_BUDGET = 8_000
    const val INDEX_MIN_DESCRIPTION = 60

    fun budget(contextTokens: Int?): Int =
        if (contextTokens == null || contextTokens <= 0) {
            INDEX_DEFAULT_BUDGET
        } else {
            (contextTokens * 0.02 * 3).toInt().coerceAtLeast(4_000)
        }

    fun recommend(entries: List<GuideEntry>, count: Int = RECOMMEND_COUNT): List<GuideEntry> =
        entries.sortedWith(compareBy<GuideEntry> { it.rank }.thenBy { it.name.lowercase() }).take(count)

    fun index(entries: List<GuideEntry>, contextTokens: Int? = null): String {
        if (entries.isEmpty()) return ""
        val maxTokens = budget(contextTokens)
        val sorted = entries.sortedWith(compareBy<GuideEntry> { it.rank }.thenBy { it.name.lowercase() })
        var descLimit = INDEX_DESCRIPTION_CHARS
        while (descLimit >= INDEX_MIN_DESCRIPTION) {
            val text = sorted.joinToString("\n") { e ->
                val d = e.description.replace('\n', ' ').trim().take(descLimit)
                "- ${e.name}: $d"
            }
            if (TokenEstimate.of(text) <= maxTokens) return text
            descLimit -= 20
        }
        val fallback = sorted.joinToString("\n") { e ->
            "- ${e.name}: ${e.description.replace('\n', ' ').trim().take(INDEX_MIN_DESCRIPTION)}"
        }
        return TokenEstimate.clip(fallback, maxTokens)
    }
}
