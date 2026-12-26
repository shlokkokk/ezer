package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Says which control a text read from the picture stands on. */
object TextLinks {
    /** This share of a line has to lie on the control. */
    private const val MOST = 0.9

    private const val CLEARLY_BIGGER = 1.2

    private class Placed(val path: String, val node: UiTreeNode, val layer: Int)

    /** Null when no text could be told for sure. Texts are named by their place in [ocr]. */
    fun json(s: ScreenSnapshot, ocr: List<VisibleTextLine>): JsonObject? {
        if (ocr.isEmpty()) return null
        val nodes = ArrayList<Placed>()
        fun add(n: UiTreeNode, path: String, layer: Int) {
            nodes += Placed(path, n, layer)
            n.children.forEachIndexed { i, c -> add(c, "$path/$i", layer) }
        }
        for (w in s.windows) w.nodes.forEachIndexed { i, n -> add(n, "w${w.id}/$i", w.layer) }
        val found = LinkedHashMap<String, Pair<Placed, MutableList<Int>>>()
        ocr.forEachIndexed { i, line -> control(nodes, line)?.let { found.getOrPut(it.path) { it to ArrayList() }.second += i } }
        if (found.isEmpty()) return null
        return buildJsonObject {
            putJsonArray("ocrToControl") {
                for ((c, lines) in found.values) addJsonObject {
                    put("treePath", c.path)
                    c.node.ref?.let { put("ref", it) }
                    putJsonArray("bounds") { c.node.bounds.forEach { add(JsonPrimitive(it)) } }
                    putJsonArray("ocrIndexes") { lines.forEach { add(JsonPrimitive(it)) } }
                }
            }
        }
    }

    /** The smallest control below [line], unless another one of about that size, neither inside nor around it, lies there as well or a higher window covers it. */
    private fun control(nodes: List<Placed>, line: VisibleTextLine): Placed? {
        if (line.bounds.size != 4) return null
        val below = nodes.filter { covers(it.node.bounds, line.bounds) }
        val top = below.maxOfOrNull { it.layer } ?: return null
        val controls = below.filter { it.layer == top && it.node.clickable && it.node.enabled && !it.node.secret }
        val inner = controls.minWithOrNull(compareBy({ area(it.node.bounds) }, { -it.path.count { c -> c == '/' } })) ?: return null
        val rival = area(inner.node.bounds) * CLEARLY_BIGGER
        return inner.takeIf { controls.all { c -> c === inner || area(c.node.bounds) > rival || inner.path.startsWith(c.path + "/") || c.path.startsWith(inner.path + "/") } }
    }

    private fun covers(node: List<Int>, line: List<Int>): Boolean {
        if (node.size != 4) return false
        val both = listOf(maxOf(node[0], line[0]), maxOf(node[1], line[1]), minOf(node[2], line[2]), minOf(node[3], line[3]))
        return both[0] < both[2] && both[1] < both[3] && area(both) >= area(line) * MOST
    }

    private fun area(b: List<Int>) = (b[2] - b[0]).toLong().coerceAtLeast(0) * (b[3] - b[1]).coerceAtLeast(0)
}
