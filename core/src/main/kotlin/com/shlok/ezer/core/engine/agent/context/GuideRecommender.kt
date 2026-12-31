package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.GuideInfo
import com.shlok.ezer.core.engine.knowledge.KNOWLEDGE_KINDS
import com.shlok.ezer.core.engine.knowledge.KnowledgeIndex
import com.shlok.ezer.core.engine.knowledge.PERSONAL_KIND
import com.shlok.ezer.core.engine.knowledge.RECOMMEND_MIN_SCORE
import com.shlok.ezer.core.engine.knowledge.SKILL_KINDS
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.skills.PLUGIN_KIND
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal const val SKILL_INDEX_HEADER = "All skills you have, one line each (when one fits this task, read its full text with skill_read before acting on it):"
internal const val KNOWLEDGE_INDEX_HEADER = "App and website knowledge you can refer to (read the full text with knowledge_read when needed):"
internal const val INDEX_DESCRIPTION_CHARS = 200
internal const val INDEX_DEFAULT_BUDGET = 8000

/** The list of what Ezer can read up on: the knowledge that fits the task, and every skill. */
internal object GuideRecommender {
    private const val KNOWLEDGE_LINES = 3
    private const val SHORTEST_DESCRIPTION = 60
    private const val SMALLEST_BUDGET = 4000
    private val SPACES = Regex("\\s+")

    fun id(info: GuideInfo) = "${info.kind}:${info.name}"
    fun line(info: GuideInfo) = entry(info, info.description)
    private fun entry(info: GuideInfo, description: String) = "- ${id(info)}(${info.display}): $description"

    fun index(catalog: GuideCatalog, task: String, contextTokens: Int? = null): String? {
        val knowledge = catalog.find(task, limit = KNOWLEDGE_LINES, minScore = RECOMMEND_MIN_SCORE).filter { it.kind in KNOWLEDGE_KINDS }
        val skills = catalog.items.filter { it.indexed && it.kind in SKILL_KINDS }.sortedWith(compareBy(::rank, GuideInfo::name))
        val parts = mutableListOf<String>()
        if (knowledge.isNotEmpty()) parts += KNOWLEDGE_INDEX_HEADER + knowledge.joinToString("") { "\n" + line(it) }
        if (skills.isNotEmpty()) parts += SKILL_INDEX_HEADER + "\n" + skillLines(skills, budget(contextTokens))
        return parts.joinToString("\n").ifEmpty { null }
    }

    /** In characters: a fiftieth of what the model can read, at three characters for a token. */
    fun budget(contextTokens: Int?): Int = if (contextTokens == null || contextTokens <= 0) INDEX_DEFAULT_BUDGET else (contextTokens * 0.06).toInt().coerceAtLeast(SMALLEST_BUDGET)

    /** Those of the app first, then the user's own, then those of plugins, then what was brought in from elsewhere. */
    private fun rank(info: GuideInfo): Int = when (info.kind) {
        KnowledgeIndex.SKILL -> 0
        PERSONAL_KIND -> if (info.imported) 3 else 1
        PLUGIN_KIND -> 2
        else -> 3
    }

    /** Descriptions get shorter before a skill is left out. */
    internal fun skillLines(skills: List<GuideInfo>, budget: Int): String {
        fun written(max: Int) = skills.map { info ->
            val d = info.description.replace(SPACES, " ").trim()
            entry(info, if (d.length > max) d.takeWhole(max - 1) + "…" else d)
        }
        fun room(lines: List<String>) = lines.sumOf { it.length + 1 }
        var lines = written(INDEX_DESCRIPTION_CHARS)
        if (room(lines) > budget) lines = written((INDEX_DESCRIPTION_CHARS * budget / room(lines)).coerceAtLeast(SHORTEST_DESCRIPTION))
        var used = 0
        val kept = lines.takeWhile { used += it.length + 1; used <= budget }
        val more = lines.size - kept.size
        return (if (more == 0) kept else kept + "($more more skills are not listed here; find them with skill_search by what the task needs.)").joinToString("\n")
    }

    /** The name of one of the user's own skills when a step has read it. */
    fun viewedPersonal(verb: Verb?, content: JsonObject): String? {
        fun text(name: String) = (content[name] as? JsonPrimitive)?.contentOrNull
        val read = verb == Verb.SkillRead && content["ok"] == JsonPrimitive(true) && text("kind") == PERSONAL_KIND
        return if (read) text("name") else null
    }
}
