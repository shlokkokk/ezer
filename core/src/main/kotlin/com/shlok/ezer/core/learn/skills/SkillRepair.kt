package com.shlok.ezer.core.learn.skills

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.parseArgs
import kotlinx.serialization.json.JsonPrimitive

/** When a skill worked only after detours, and what a correction of it may touch. The user decides about every correction. */
object SkillRepair {
    const val MIN_STUMBLES = 2
    const val ID_PREFIX = "repair-"
    internal const val UNCHANGED = "UNCHANGED"

    /** The same suggestion for the same text of the skill always has the same number, so one that was declined is known again. */
    fun id(skill: PersonalSkill): String = "$ID_PREFIX${skill.name}-${PersonalSkills.version(skill.markdown)}"

    /** One slip happens to everybody. Several actions that failed or did nothing after the skill was read point at the skill. */
    fun stumbled(events: List<RunEvent>, skill: String, tools: ToolIndex): Boolean {
        val readAt = events.filterIsInstance<RunEvent.SkillUsed>().filter { it.name == skill }.minOfOrNull { it.atMs } ?: return false
        return events.count { e ->
            e is RunEvent.ToolResult && e.atMs > readAt && tools.verb(e.tool) in ACTION_VERBS &&
                (e.changed == false || parseArgs(e.resultJson)["ok"] == JsonPrimitive(false))
        } >= MIN_STUMBLES
    }

    /** The header decides when the skill is picked and the last section when it stops. Both stay as they were, whatever the model wrote. */
    fun keep(old: String, new: String): String {
        val before = parts(old)
        val after = parts(new)
        val stop = before.sections.filter(::isStop)
        val rest = after.sections.filterNot(::isStop)
        return (listOf(before.head) + after.intro + rest + stop).filter { it.isNotBlank() }.joinToString("\n") { it.trimEnd() }
    }

    /** An address or an app that neither the skill nor this task knew: somebody else's text got in. */
    fun stranger(old: String, new: String, visited: Set<String>): String? {
        val known = ADDRESS.findAll(old).map { it.value.lowercase() }.toSet() + visited.map { it.lowercase() }
        return ADDRESS.findAll(new).map { it.value.lowercase() }.firstOrNull { a -> known.none { it == a || it.endsWith(".$a") || it.endsWith("/$a") } }
    }

    private class Parts(val head: String, val intro: String, val sections: List<String>)

    private fun isStop(section: String) = section.removePrefix("## ").trimStart().startsWith(SkillDrafter.SECTIONS.last())

    private fun parts(md: String): Parts {
        val lines = md.replace("\r\n", "\n").lines()
        val end = if (lines.firstOrNull()?.trimEnd() == "---") (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" } else null
        val body = lines.drop((end ?: -1) + 1)
        val starts = body.indices.filter { body[it].startsWith("## ") }
        return Parts(
            lines.take((end ?: -1) + 1).joinToString("\n"), body.take(starts.firstOrNull() ?: body.size).joinToString("\n"),
            starts.mapIndexed { i, s -> body.subList(s, starts.getOrElse(i + 1) { body.size }).joinToString("\n") },
        )
    }

    private val ADDRESS = Regex("(?i)(?<![\\w.])(?:[a-z0-9_-]+\\.)+[a-z][a-z0-9_]+")
}
