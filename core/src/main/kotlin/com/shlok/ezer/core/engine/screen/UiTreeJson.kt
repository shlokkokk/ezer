package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How the elements of a screen lie in each other. Their texts and places stand with the elements, under the same names. */
object UiTreeJson {
    fun windows(s: ScreenSnapshot): JsonArray = JsonArray(s.windows.map { w ->
        buildJsonObject {
            put("id", w.id); put("type", w.type); put("layer", w.layer)
            w.title?.let { put("title", it) }
            w.packageName?.let { put("packageName", it) }
            if (w.active) put("active", true)
            if (w.focused) put("focused", true)
            put("nodes", JsonArray(w.nodes.map(::whole)))
        }
    })

    private fun whole(n: UiTreeNode): JsonObject = if (n.children.isEmpty()) alone(n) else JsonObject(alone(n) + ("children" to JsonArray(n.children.map(::whole))))

    private fun alone(n: UiTreeNode): JsonObject = buildJsonObject {
        put("role", n.role)
        n.ref?.let { put("ref", it) }
        if (n.clickable) put("clickable", true)
        if (n.longClickable) put("longClickable", true)
        if (n.editable) put("editable", true)
        if (n.scrollable) put("scrollable", true)
        if (n.checkable) put("checked", n.checked)
        if (n.selected) put("selected", true)
        if (!n.enabled) put("enabled", false)
        if (n.focused) put("focused", true)
        if (n.secret) put("secret", true)
        if (n.wheel) put("wheel", true)
    }

    /** What is different: nodes that are new or changed, and the places that are gone. What hangs below a new or lost node is told with it. */
    fun changes(before: ScreenSnapshot, current: ScreenSnapshot): JsonObject {
        val was = places(before.windows)
        val now = places(current.windows)
        val updated = now.mapNotNull { (path, n) ->
            val old = was[path]
            val node = when {
                old != null -> alone(n).takeIf { it != alone(old) }
                above(path).let { it in now && it !in was } -> null
                else -> whole(n)
            } ?: return@mapNotNull null
            buildJsonObject { put("path", path); put("node", node) }
        }
        val removed = was.keys.filter { it !in now && above(it).let { up -> up !in was || up in now } }
        return buildJsonObject { put("updated", JsonArray(updated)); put("removed", JsonArray(removed.map(::JsonPrimitive))) }
    }

    /** The same windows, whatever is in them. */
    fun sameWindows(a: ScreenSnapshot, b: ScreenSnapshot): Boolean = a.windows.map { it.copy(nodes = emptyList()) } == b.windows.map { it.copy(nodes = emptyList()) }

    private fun places(windows: List<UiWindowTree>): Map<String, UiTreeNode> = LinkedHashMap<String, UiTreeNode>().apply {
        fun walk(path: String, nodes: List<UiTreeNode>) { nodes.forEachIndexed { i, n -> put("$path/$i", n); walk("$path/$i", n.children) } }
        windows.forEach { walk("w${it.id}", it.nodes) }
    }

    private fun above(path: String) = path.substringBeforeLast('/')
}
