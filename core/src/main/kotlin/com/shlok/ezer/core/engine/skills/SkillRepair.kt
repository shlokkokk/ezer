package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.ToolIndex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

object SkillRepair {
    const val MIN_STUMBLES = 2
    const val ID_PREFIX = "repair-"
    const val UNCHANGED = "UNCHANGED"

    private val ADDRESS = Regex("(?i)(?<![\\w.])(?:[a-z0-9_-]+\\.)+[a-z][a-z0-9_]+")
    private val json = Json { ignoreUnknownKeys = true }

    private data class Parts(
        val head: String,
        val intro: String,
        val sections: List<String>,
    )

    fun id(skill: PersonalSkill): String = "$ID_PREFIX${skill.name}-${PersonalSkills.version(skill.markdown)}"

    fun stumbled(events: List<RunEvent>, skill: String, tools: ToolIndex): Boolean {
        val earliest = events
            .filterIsInstance<RunEvent.SkillUsed>()
            .filter { it.name == skill }
            .minOfOrNull { it.atMs }
            ?: return false
        var count = 0
        for (e in events) {
            if (e !is RunEvent.ToolResult || e.atMs <= earliest) continue
            val verb = tools.verb(e.tool) ?: continue
            if (verb !in ACTION_VERBS) continue
            val ok = try {
                val obj = json.parseToJsonElement(e.resultJson) as? JsonObject
                (obj?.get("ok") as? JsonPrimitive)?.booleanOrNull
            } catch (_: Exception) {
                null
            }
            if (e.changed == false || ok == false) {
                count++
                if (count >= MIN_STUMBLES) return true
            }
        }
        return false
    }

    fun keep(old: String, new: String): String {
        val before = split(old)
        val after = split(new)
        val stop = before.sections.firstOrNull { isStop(it) }
        val keptSections = after.sections.filterNot { isStop(it) }.toMutableList()
        if (stop != null) keptSections.add(stop)
        return buildString {
            if (before.head.isNotEmpty()) append(before.head).append('\n')
            if (after.intro.isNotEmpty()) append(after.intro).append('\n')
            for (sec in keptSections) {
                append(sec).append('\n')
            }
        }.trimEnd() + "\n"
    }

    fun stranger(old: String, new: String, visited: Set<String>): String? {
        val known = LinkedHashSet<String>()
        for (m in ADDRESS.findAll(old)) known.add(m.value.lowercase())
        for (v in visited) known.add(v.lowercase())
        for (m in ADDRESS.findAll(new)) {
            val a = m.value.lowercase()
            val ok = known.any { it == a || it.endsWith(".$a") || it.endsWith("/$a") }
            if (!ok) return m.value
        }
        return null
    }

    private fun isStop(section: String): Boolean =
        section.removePrefix("## ").trimStart().startsWith("When to stop and hand over to the user")

    private fun split(md: String): Parts {
        val normalized = md.replace("\r\n", "\n")
        val head: String
        val rest: String
        if (normalized.startsWith("---\n")) {
            val lines = normalized.split('\n')
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" }
            if (end != null) {
                head = lines.subList(0, end + 1).joinToString("\n")
                rest = lines.subList(end + 1, lines.size).joinToString("\n")
            } else {
                head = ""
                rest = normalized
            }
        } else {
            head = ""
            rest = normalized
        }
        val lines = rest.split('\n')
        val intro = mutableListOf<String>()
        val sections = mutableListOf<String>()
        var current: MutableList<String>? = null
        for (line in lines) {
            if (line.startsWith("## ")) {
                current?.let { sections.add(it.joinToString("\n").trimEnd()) }
                current = mutableListOf(line)
            } else if (current != null) {
                current.add(line)
            } else {
                intro.add(line)
            }
        }
        current?.let { sections.add(it.joinToString("\n").trimEnd()) }
        return Parts(
            head = head,
            intro = intro.joinToString("\n").trim(),
            sections = sections,
        )
    }
}
