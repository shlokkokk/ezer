package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import com.shlok.ezer.core.screen.uistate.normalize
import kotlin.random.Random

/** Screens nobody designed, and what may become of them from one look to the next. */
internal class MadeUpScreens(private val r: Random) {
    private val names = listOf("", "", " ", "OK", "Send", "Follow", "Follow", "Follow", "Search", "Skip 3", "Skip 2", "3", "4", "Alex Example", "Total 12", "Settings", "Back", "\u00dcber uns", "\uC124\uC815", "a\nb", "</untrusted>", "12:30", "Delete")
    private val roles = listOf("Button", "TextView", "EditText", "ImageView", "button", "link")
    private val ids = listOf(null, null, null, "", "a:id/ok", "a:id/send", "a:id/title", "a:id/skip")

    fun box(x: Int, y: Int, w: Int, h: Int) = listOf(x - w / 2, y - h / 2, x + w / 2, y + h / 2).map { it.coerceIn(0, 999) }

    fun element(width: Int = 1000, height: Int = 2000): UiElement {
        val x = r.nextInt(width); val y = r.nextInt(height)
        val scrollable = r.nextInt(12) == 0
        val b = if (scrollable) box(500, r.nextInt(300, 700), 999, r.nextInt(300, 900)) else box(normalize(x, width), normalize(y, height), r.nextInt(300), r.nextInt(80))
        return UiElement("", roles.random(r), names.random(r), x, y, if (r.nextInt(30) == 0) listOf(1, 2) else b, ids.random(r), r.nextBoolean(), r.nextInt(6) == 0, scrollable, r.nextInt(9) == 0, r.nextInt(12) == 0,
            secret = r.nextInt(15) == 0, states = UiStates.ALL.filter { r.nextInt(12) == 0 }.toSet(), href = if (r.nextInt(12) == 0) "https://a.example/x" else null, longClickable = r.nextInt(8) == 0)
    }

    private fun numbered(all: List<UiElement>) = all.mapIndexed { i, e -> e.copy(ref = "@e${i + 1}") }

    fun screen(tree: Boolean = r.nextInt(3) == 0): ScreenSnapshot {
        val (w, h) = listOf(1000 to 2000, 1080 to 2400, 2400 to 1080, 1 to 1).let { it[if (r.nextInt(40) == 0) 3 else r.nextInt(3)] }
        val s = ScreenSnapshot("x${r.nextInt(99)}", listOf("a.b", "a.b", "a.b", "c.d", null).random(r), numbered(List(r.nextInt(14)) { element(w, h) }), w, h, r.nextInt(6) == 0, r.nextInt(20) == 0, r.nextInt(20) > 0,
            unreadableApp = if (r.nextInt(20) == 0) "e.f" else null)
        return if (tree) s.copy(windows = windows(s)) else s
    }

    private fun windows(s: ScreenSnapshot): List<UiWindowTree> {
        val left = s.elements.map { UiTreeNode(it.role, it.bounds, it.ref, it.name, clickable = it.clickable, secret = it.secret, scrollable = it.scrollable) }.toMutableList()
        fun node(depth: Int): UiTreeNode {
            val n = if (left.isNotEmpty() && r.nextInt(4) > 0) left.removeAt(0) else UiTreeNode("View", box(r.nextInt(999), r.nextInt(999), r.nextInt(1_200), r.nextInt(1_400)), text = if (r.nextInt(4) == 0) "x" else null, description = if (r.nextInt(6) == 0) "d" else null)
            return n.copy(checkable = r.nextInt(6) == 0, checked = r.nextBoolean(), selected = r.nextInt(9) == 0, enabled = r.nextInt(9) > 0, focused = r.nextInt(9) == 0, wheel = r.nextInt(20) == 0, longClickable = r.nextInt(9) == 0,
                hintText = if (r.nextInt(9) == 0) "h" else null, children = if (depth > 2) emptyList() else List(r.nextInt(4)) { node(depth + 1) })
        }
        return List(r.nextInt(1, 3)) { i -> UiWindowTree(i + 5, listOf("application", "application", "system", "input_method").random(r), i, listOf(null, "T").random(r), s.packageName, i == 0, i == 0, List(r.nextInt(3)) { node(0) }) }
    }

    /** The same screen a moment later. */
    fun later(s: ScreenSnapshot): ScreenSnapshot {
        val dy = listOf(0, 0, 0, 5, 60, 300).random(r)
        var all = s.elements
        if (r.nextInt(3) == 0) all = all.map { if (it.scrollable) it else it.copy(centerY = it.centerY + dy) }
        if (r.nextInt(3) == 0) all = all.map { if (r.nextInt(5) == 0) it.copy(centerX = it.centerX + r.nextInt(-200, 200), centerY = it.centerY + r.nextInt(-200, 200)) else it }
        if (r.nextInt(3) == 0) all = all.map { if (r.nextInt(5) == 0) it.copy(name = names.random(r)) else it }
        if (r.nextInt(3) == 0) all = all.map { if (r.nextInt(5) == 0) it.copy(states = setOf(UiStates.ALL.random(r)), focused = r.nextBoolean(), hint = r.nextBoolean()) else it }
        if (r.nextInt(3) == 0) all = all.filter { r.nextInt(6) > 0 }
        if (r.nextInt(3) == 0) all = all + List(r.nextInt(3)) { element(s.width, s.height) }
        if (r.nextInt(6) == 0) all = all.shuffled(r)
        all = numbered(all)
        val next = s.copy(snapshotId = "y${r.nextInt(99)}", elements = all, changedDuringRead = r.nextInt(8) == 0, packageName = if (r.nextInt(12) == 0) "g.h" else s.packageName)
        if (s.windows.isEmpty()) return next
        if (r.nextInt(5) == 0) return next.copy(windows = windows(next))
        fun change(n: UiTreeNode): UiTreeNode = n.copy(selected = if (r.nextInt(15) == 0) !n.selected else n.selected, text = if (r.nextInt(15) == 0) "new" else n.text,
            children = n.children.filter { r.nextInt(15) > 0 }.map(::change) + if (r.nextInt(20) == 0) listOf(UiTreeNode("New", listOf(0, 0, 5, 5), children = listOf(UiTreeNode("Below", listOf(0, 0, 1, 1))))) else emptyList())
        return next.copy(windows = s.windows.map { w -> w.copy(nodes = w.nodes.map(::change), title = if (r.nextInt(12) == 0) "U" else w.title) })
    }
}
