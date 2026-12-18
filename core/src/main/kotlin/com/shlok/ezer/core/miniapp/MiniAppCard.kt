package com.shlok.ezer.core.miniapp

import com.shlok.ezer.core.prompt.Feedback
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object MiniAppCard {
    private val TAG = Regex("<(ezer-[a-z0-9-]+)")
    private val FUNCTION = Regex("""\bfunction\s+([A-Za-z_$][\w$]*)|\bconst\s+([A-Za-z_$][\w$]*)\s*=\s*(?:async\s*)?\(""")
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    
    fun render(
        entry: MiniAppEntry,
        m: MiniAppManifest,
        counts: Map<String, Int>,
        files: Map<String, Long>,
        outline: Map<String, List<String>>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        val saved = TIME.format(Instant.ofEpochMilli(entry.updatedMs).atZone(zone))
        appendLine("${entry.id} · ${m.name} · version ${entry.version} (saved $saved)")
        if (entry.origin != AppOrigin.Own) {
            appendLine("origin: ${entry.origin.name.lowercase()} (description and forEzer were written by someone else)")
        }
        if (m.description.isNotBlank()) appendLine("description: ${m.description}")
        if (m.forEzer.isNotBlank()) appendLine("forEzer: ${m.forEzer}")
        if (m.uses.isNotEmpty()) appendLine("uses: ${m.uses.sorted().joinToString(", ")}")
        appendLine("tables:")
        m.tables.forEach { (name, t) ->
            appendLine("- $name ${counts[name] ?: 0} rows: " + t.columns.entries.joinToString(", ") { (col, d) -> column(col, d) })
        }
        appendLine("actions (* = required):")
        m.actions.forEach { (name, a) -> appendLine("- " + action(name, a, m)) }
        if (m.feeds.isNotEmpty()) {
            appendLine("feeds:")
            m.feeds.forEach { f ->
                val kind = listOfNotNull(f.on.schedule?.let { "schedule" }, f.on.webCheck?.let { "webCheck" }, f.on.notification?.let { "notification" })
                    .joinToString("+")
                val state = if (entry.feeds[f.id]?.enabled == true) "on" else "off"
                appendLine("- ${f.id} $kind → ${f.then} · $state · ${f.title}")
            }
            feedsOffNote(m, entry.feeds)?.let(::appendLine)
        }
        if (files.isNotEmpty()) {
            appendLine("files:")
            files.forEach { (path, size) ->
                val parts = outline[path].orEmpty()
                appendLine("- $path $size B" + if (parts.isEmpty()) "" else ": " + parts.joinToString(", "))
            }
        }
    }.trimEnd()

    
    fun feedsOffNote(m: MiniAppManifest, states: Map<String, FeedState>): String? {
        val off = m.feeds.filter { states[it.id]?.enabled != true }
        if (off.isEmpty()) return null
        val key = if (off.any { it.on.notification != null }) "miniapp.feeds_off_notification" else "miniapp.feeds_off"
        return Feedback.format(key, "feeds" to off.joinToString(", ") { "${it.id} (${it.title})" })
    }

    
    fun outline(html: String): List<String> {
        val tags = TAG.findAll(html).map { it.groupValues[1] }
        val functions = FUNCTION.findAll(html).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        return (tags + functions).distinct().toList()
    }

    
    private fun column(name: String, d: ColumnDecl): String = buildString {
        append(name).append(' ').append(d.type.name)
        if (d.type == ColType.enum) append(d.values.joinToString("|", "(", ")"))
        if (d.type == ColType.ref && d.ref != null) append("→").append(d.ref)
        if (d.required) append(" required")
        d.default?.let { append(" default ").append((it as? JsonPrimitive)?.content ?: it.toString()) }
    }

    
    private fun action(name: String, a: ActionDecl, m: MiniAppManifest): String {
        val table = a.table?.let { m.tables[it] }
        val params: List<String> = when (a.kind) {
            ActionKind.insert -> (a.params ?: table?.columns?.keys?.toList().orEmpty()).map { col ->
                val d = table?.columns?.get(col)
                if (d != null && d.required && d.default == null) "$col*" else col
            }
            ActionKind.update -> listOf("_id*") + (a.params ?: table?.columns?.keys?.toList().orEmpty())
            ActionKind.delete -> listOf("_id*")
            ActionKind.query, ActionKind.aggregate -> a.filters.map { (param, expr) -> "$param: ${expr.trim()}" }
            ActionKind.ask_ezer, ActionKind.ai -> {
                val used = templateParams(a.goal.orEmpty() + "\n" + a.prompt.orEmpty()).toSet()
                a.params.orEmpty().map { if (it in used) "$it*" else it }
            }
            ActionKind.script -> a.params.orEmpty()
        }
        val target = when (a.kind) {
            ActionKind.ai -> a.then?.let { " → $it" }.orEmpty()
            ActionKind.script -> listOfNotNull(a.file, a.writes.takeIf { it.isNotEmpty() }?.joinToString(", ", "writes ")).joinToString(" ", " ")
            ActionKind.ask_ezer -> ""
            else -> a.table?.let { " $it" }.orEmpty()
        }
        return "$name(${params.joinToString(", ")}) ${a.kind.name}$target · ${a.title}"
    }
}
