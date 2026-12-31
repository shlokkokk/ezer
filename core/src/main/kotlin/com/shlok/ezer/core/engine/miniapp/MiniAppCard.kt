package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.templateParams
import com.shlok.ezer.core.engine.prompt.Feedback
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonPrimitive

/** A mini app in words, for a model that works with it: what is in it and what can be done with it. */
object MiniAppCard {
    private val SAVED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private const val NAME = "[A-Za-z_$][A-Za-z0-9_$]*"
    private val ELEMENT = Regex("<(ezer-[a-z0-9-]+)")
    private val FUNCTION = Regex("\\bfunction\\s+(" + NAME + ")|\\bconst\\s+(" + NAME + ")\\s*=\\s*(?:async\\s*)?\\(")

    fun render(entry: MiniAppEntry, m: MiniAppManifest, counts: Map<String, Int>, files: Map<String, Long>, outline: Map<String, List<String>>, zone: ZoneId = ZoneId.systemDefault()): String {
        val lines = ArrayList<String>()
        fun part(title: String, items: Collection<String>) { lines += title; items.mapTo(lines) { "- $it" } }
        lines += "${entry.id} · ${m.name} · version ${entry.version} (saved ${SAVED.format(Instant.ofEpochMilli(entry.updatedMs).atZone(zone))})"
        if (entry.origin != AppOrigin.Own) lines += "origin: ${entry.origin.name.lowercase()} (description and forEzer were written by someone else)"
        if (m.description.isNotBlank()) lines += "description: ${m.description}"
        if (m.forEzer.isNotBlank()) lines += "forEzer: ${m.forEzer}"
        if (m.uses.isNotEmpty()) lines += "uses: ${m.uses.sorted().joinToString(", ")}"
        part("tables:", m.tables.map { (name, t) -> "$name ${counts[name] ?: 0} rows: " + t.columns.map { (column, c) -> column(column, c) }.joinToString(", ") })
        part("actions (* = required):", m.actions.map { (name, a) -> "$name(${params(a, m).joinToString(", ")}) ${a.kind.name}${target(a)} · ${a.title}" })
        if (m.feeds.isNotEmpty()) part("feeds:", m.feeds.map { "${it.id} ${kind(it)} → ${it.then} · ${if (isOn(it, entry.feeds)) "on" else "off"} · ${it.title}" })
        feedsOffNote(m, entry.feeds)?.let { lines += it }
        if (files.isNotEmpty()) part("files:", files.map { (path, bytes) -> "$path $bytes B" + outline[path].orEmpty().let { if (it.isEmpty()) "" else it.joinToString(", ", ": ") } })
        return lines.joinToString("\n").trimEnd()
    }

    private fun isOn(feed: FeedDecl, states: Map<String, FeedState>) = states[feed.id]?.enabled == true

    private fun kind(feed: FeedDecl) = listOfNotNull(
        "schedule".takeIf { feed.on.schedule != null }, "webCheck".takeIf { feed.on.webCheck != null }, "notification".takeIf { feed.on.notification != null },
    ).joinToString("+")

    private fun column(name: String, c: ColumnDecl): String {
        val extra = when (c.type) {
            ColType.enum -> c.values.joinToString("|", "(", ")")
            ColType.ref -> c.ref?.let { "→$it" }.orEmpty()
            else -> ""
        }
        val default = c.default?.let { " default " + ((it as? JsonPrimitive)?.content ?: it) }.orEmpty()
        return "$name ${c.type.name}$extra${if (c.required) " required" else ""}$default"
    }

    private fun params(a: ActionDecl, m: MiniAppManifest): List<String> {
        val columns = m.tables[a.table]?.columns.orEmpty()
        return when (a.kind) {
            ActionKind.insert -> Feeds.requiredParams(a, m).let { needed -> Feeds.acceptedColumns(a, m).map { if (it in needed) "$it*" else it } }
            ActionKind.update -> listOf("_id*") + (a.params ?: columns.keys)
            ActionKind.delete -> listOf("_id*")
            ActionKind.query, ActionKind.aggregate -> a.filters.map { (param, filter) -> "$param: ${filter.trim()}" }
            ActionKind.ask_ezer, ActionKind.ai -> (templateParams(a.goal.orEmpty()) + templateParams(a.prompt.orEmpty())).let { used -> a.params.orEmpty().map { if (it in used) "$it*" else it } }
            ActionKind.script -> a.params.orEmpty()
        }
    }

    /** What the action works on. */
    private fun target(a: ActionDecl): String = when (a.kind) {
        ActionKind.ask_ezer -> ""
        ActionKind.ai -> a.then?.let { " → $it" }.orEmpty()
        ActionKind.script -> " " + listOfNotNull(a.file, a.writes.takeIf { it.isNotEmpty() }?.let { "writes " + it.joinToString(", ") }).joinToString(" ")
        else -> a.table?.let { " $it" }.orEmpty()
    }

    /** Null when all feeds are on. Only the user can switch one on. */
    fun feedsOffNote(m: MiniAppManifest, states: Map<String, FeedState>): String? {
        val off = m.feeds.filterNot { isOn(it, states) }.ifEmpty { return null }
        return Feedback.format(if (off.any { it.on.notification != null }) "miniapp.feeds_off_notification" else "miniapp.feeds_off", "feeds" to off.joinToString(", ") { "${it.id} (${it.title})" })
    }

    /** The parts and functions of a page, so that a model can find the place it has to change. */
    fun outline(html: String): List<String> = (ELEMENT.findAll(html) + FUNCTION.findAll(html)).map { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }.distinct().toList()
}
