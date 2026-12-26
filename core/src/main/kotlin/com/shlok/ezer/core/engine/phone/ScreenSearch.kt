package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Finds elements on a screen that was read, and joins what several screens of one list say. */
internal object ScreenSearch {
    /** Everything given has to fit. A part of the text is enough, and case does not count. */
    data class Query(val text: String? = null, val resourceId: String? = null, val role: String? = null) {
        val empty: Boolean get() = text.isNullOrBlank() && resourceId.isNullOrBlank() && role.isNullOrBlank()

        fun fits(said: String, id: String?, kind: String): Boolean =
            (text == null || said.contains(text, ignoreCase = true)) && (resourceId == null || id.orEmpty().contains(resourceId, ignoreCase = true)) && (role == null || kind.contains(role, ignoreCase = true))
    }

    private class Found(val total: Int, val shown: List<JsonObject>)

    fun find(screen: ScreenSnapshot, query: Query, limit: Int): JsonObject {
        val found = if (screen.windows.isEmpty()) among(screen.elements, query, limit) else inTree(screen, query, limit)
        return buildJsonObject {
            put("snapshotId", screen.snapshotId)
            put("currentApp", screen.appInFront)
            put("total", found.total)
            put("truncated", found.total > found.shown.size)
            put("matches", JsonArray(found.shown))
        }
    }

    private fun inTree(screen: ScreenSnapshot, query: Query, limit: Int): Found {
        var total = 0
        val shown = ArrayList<JsonObject>()
        fun visit(node: UiTreeNode, parents: List<String>, tappable: String?) {
            val tap = if (node.clickable) node.ref ?: tappable else tappable
            // What is typed into a secret field stays out. What the field is called does not, or nobody could find it.
            val said = listOfNotNull(node.text.takeUnless { node.secret }, node.description, node.hintText).filter { it.isNotBlank() }.joinToString(" ")
            if (query.fits(said, node.resourceId, node.role)) {
                total++
                if (shown.size < limit) shown += entry(
                    node.ref, tap, node.ref.takeIf { node.editable }, node.role,
                    if (node.secret) null else said.ifEmpty { if (node.clickable) below(node) else null }, node.resourceId, node.bounds, parents.takeLast(PARENTS), node.clickable, node.editable, node.scrollable, node.enabled,
                )
            }
            if (node.children.isEmpty()) return
            val inside = parents + listOfNotNull(node.called)
            node.children.forEach { visit(it, inside, tap) }
        }
        for (w in screen.windows) w.nodes.forEach { visit(it, listOfNotNull(w.title, w.packageName).filter(String::isNotBlank), null) }
        return Found(total, shown)
    }

    private fun among(elements: List<UiElement>, query: Query, limit: Int): Found {
        val all = elements.filter { query.fits(if (it.secret) "" else it.name, it.resourceId, it.role) }
        return Found(all.size, all.take(limit).map { e ->
            entry(e.ref, e.ref.takeIf { e.clickable }, e.ref.takeIf { e.editable }, e.role, e.name.takeUnless { e.secret }, e.resourceId, e.bounds, emptyList(), e.clickable, e.editable, scrollable = false, enabled = true)
        })
    }

    private fun entry(
        ref: String?, tap: String?, edit: String?, role: String, name: String?, id: String?, bounds: List<Int>, parents: List<String>, clickable: Boolean, editable: Boolean, scrollable: Boolean, enabled: Boolean,
    ) = buildJsonObject {
        ref?.let { put("ref", it) }
        tap?.let { put("actionRef", it) }
        edit?.let { put("editRef", it) }
        put("role", role)
        name?.let { put("name", it) }
        id?.let { put("resourceId", it) }
        put("bounds", JsonArray(bounds.map(::JsonPrimitive)))
        put("parents", JsonArray(parents.map(::JsonPrimitive)))
        if (clickable) put("clickable", true)
        if (editable) put("editable", true)
        if (scrollable) put("scrollable", true)
        if (!enabled) put("enabled", false)
    }

    /** A row often has no name of its own, only what lies on it. */
    fun below(node: UiTreeNode): String? {
        val words = LinkedHashSet<String>()
        fun visit(n: UiTreeNode) {
            if (words.size >= NAME_WORDS) return
            if (!n.secret) listOfNotNull(n.text, n.description).filter { it.isNotBlank() }.forEach(words::add)
            n.children.forEach(::visit)
        }
        node.children.forEach(::visit)
        return words.take(NAME_WORDS).joinToString(" ").ifEmpty { null }
    }

    /** [page] was read further down, so its first lines may be the last ones of [lines]. */
    fun appendPage(lines: List<String>, page: List<String>): List<String> = lines + page.drop(overlap(lines, page))

    fun prependPage(lines: List<String>, page: List<String>): List<String> = page.dropLast(overlap(page, lines)) + lines

    /** The most lines that end [first] and begin [second]. */
    private fun overlap(first: List<String>, second: List<String>): Int =
        (minOf(first.size, second.size) downTo 1).firstOrNull { first.subList(first.size - it, first.size) == second.subList(0, it) } ?: 0

    const val PARENTS = 8
    private const val NAME_WORDS = 20
}

/** What an element is known by to somebody who looks at the ones inside it. */
internal val UiTreeNode.called: String? get() = listOf(text.takeUnless { secret }, description, resourceId).firstOrNull { !it.isNullOrBlank() }?.take(100)

/** This node and all below, from top to bottom. */
internal fun UiTreeNode.all(): Sequence<UiTreeNode> = sequence { yield(this@all); children.forEach { yieldAll(it.all()) } }
internal fun ScreenSnapshot.nodes(): Sequence<UiTreeNode> = windows.asSequence().flatMap { w -> w.nodes.asSequence().flatMap { it.all() } }

/** The app in front, also when its window keeps its content to itself. */
internal val ScreenSnapshot.appInFront: String? get() = packageName ?: unreadableApp
