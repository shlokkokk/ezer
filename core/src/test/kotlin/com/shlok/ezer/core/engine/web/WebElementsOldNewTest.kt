package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.cap.web.cdp.InputPacing as OldPace
import com.shlok.ezer.core.cap.web.cdp.SelectMatch as OldMatch
import com.shlok.ezer.core.cap.web.cdp.SelectOption as OldOption
import com.shlok.ezer.core.cap.web.cdp.TypingRuns as OldRuns
import com.shlok.ezer.core.engine.web.cdp.InputPacing
import com.shlok.ezer.core.engine.web.cdp.SelectMatch
import com.shlok.ezer.core.engine.web.cdp.SelectOption
import com.shlok.ezer.core.engine.web.cdp.TypingRuns
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.WebInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.cap.web.ElementFusion as OldFusion

/** The list of elements of random pages, and how text and choices are put in, next to the ones they replace. */
class WebElementsOldNewTest {
    private fun <T> Random.of(all: List<T>): T = all[nextInt(all.size)]

    private class Page(val els: List<UiElement>, val ids: List<Int?>, val owners: Map<Int, String>, val frames: List<Pair<String, String?>>, val ax: List<ElementFusion.AxNode>, val boxes: Map<Int, ElementFusion.Box>, val onTop: Map<Int, Boolean>, val listeners: Set<Int>, val budget: Int)

    private fun page(r: Random): Page {
        val names = listOf("", "Go", "Buy  now", "x".repeat(120), "Home", " ")
        val frames = listOf("M" to null) + listOf("F1" to "M", "F2" to "F1", "F3" to r.of(listOf("M", "F2", "zz"))).filter { r.nextBoolean() }
        val roles = listOf("button", "link", "textbox", "StaticText", "generic", "img", "heading", "Iframe", "combobox", "checkbox", "searchbox", "PopUpButton", "RootWebArea", "ToggleButton", "slider", "menuitem", "tab", "option", "spinbutton", "listitem", "switch", "DisclosureTriangle", "row", "cell", "treeitem", "MenuListPopup", "textField", "application")
        val n = r.nextInt(1, 14)
        // A node has one number, and the tree is read in order. No circles: the old one never came back from those.
        val numbers = (0 until 14).shuffled(r)
        val ax = List(n) { i ->
            ElementFusion.AxNode("n$i", if (i == 0 || r.nextInt(5) == 0) null else "n${r.nextInt(i)}", r.of(frames).first, i, if (r.nextInt(6) == 0) null else numbers[i], r.of(roles), r.of(names), r.nextInt(6) == 0,
                listOf("disabled", "focused", "editable", "readonly", "checked").filter { r.nextInt(5) == 0 }.toSet())
        }
        // Whole CSS pixels, so that no side has to round.
        fun box() = (r.nextInt(-20, 190) * 2.0 to r.nextInt(-20, 390) * 2.0).let { (x, y) -> ElementFusion.Box(x, y, x + r.nextInt(0, 60) * 4.0, y + r.nextInt(0, 60) * 4.0) }
        val els = List(r.nextInt(8)) { i ->
            val x = r.nextInt(0, 800); val y = r.nextInt(0, 800)
            UiElement("@e${i + 1}", r.of(listOf("button", "text", "link", "input", "frame", "file", "image", "textbox")), r.of(names - " "), x, y, listOf(x, y, minOf(1000, x + r.nextInt(300)), minOf(1000, y + r.nextInt(300))), null,
                clickable = r.nextBoolean(), editable = r.nextInt(4) == 0, scrollable = r.nextInt(5) == 0, focused = r.nextInt(6) == 0, secret = r.nextInt(8) == 0)
        }
        return Page(els, els.indices.map { if (r.nextInt(4) == 0) null else numbers[it + 3] }, (0 until 12).filter { r.nextInt(3) == 0 }.associateWith { r.of(frames).first }, frames, ax,
            (0 until 12).filter { r.nextInt(5) != 0 }.associateWith { box() }, (0 until 12).filter { r.nextBoolean() }.associateWith { r.nextInt(4) != 0 }, (0 until 12).filter { r.nextInt(4) == 0 }.toSet(), r.of(listOf(400, 400, 3, 0)))
    }

    @Test fun mergingTwoViewsOfAPage() {
        for (seed in 0 until 60_000) {
            val p = page(Random(seed))
            fun oldNode(a: ElementFusion.AxNode) = OldFusion.AxNode(a.id, a.parent, a.frameId, a.order, a.backendId, a.role, a.name, a.ignored, a.states)
            val old = OldFusion.Input(p.els, p.ids, p.owners, p.frames.map { OldFusion.Frame(it.first, it.second) }, p.ax.map(::oldNode), p.boxes.mapValues { (_, b) -> OldFusion.Box(b.l, b.t, b.r, b.b) }, p.onTop, p.listeners, 2.0, 800, 1600, p.budget)
            val new = ElementFusion.Input(p.els, p.ids, p.owners, p.frames.map { ElementFusion.Frame(it.first, it.second) }, p.ax, p.boxes, p.onTop, p.listeners, 2.0, 800, 1600, p.budget)
            val asked = "$seed\n${new.page.joinToString("\n")}\n${new.pageIds}\n${new.ax.joinToString("\n")}\n${new.owners} ${new.frames}\n${new.boxes}\n${new.onTop} ${new.listeners}"
            assertEquals("candidates $asked", OldFusion.candidates(old).map { "${it.node.frameId} ${it.node.id} ${it.placeholder} ${it.ownerId}" }, ElementFusion.candidates(new).map { "${it.node.frameId} ${it.node.id} ${it.placeholder} ${it.ownerId}" })
            assertEquals("probes $asked", OldFusion.listenerProbes(old).toString(), ElementFusion.listenerProbes(new).toString())
            // The old one gives the opening a candidate is seen through, the new one what is seen of it.
            for ((a, c) in OldFusion.candidates(old).zip(ElementFusion.candidates(new))) {
                val box = p.boxes[c.node.backendId]; val seen = OldFusion.clip(old, a)?.let { o -> box?.and(ElementFusion.Box(o.l, o.t, o.r, o.b)) }?.takeIf { (it.r - it.l) * 2 >= 1 && (it.b - it.t) * 2 >= 1 }
                assertEquals("clip $asked", seen, ElementFusion.clip(new, c))
            }
            for (n in p.ax) assertEquals("subtree ${n.id} $asked", OldFusion.subtreeIds(old.ax, oldNode(n)).sorted(), ElementFusion.subtreeIds(new.ax, n).sorted())
            assertEquals("fuse $asked", OldFusion.fuse(old).run { "$elements\n${pageRefs.toSortedMap()}\n${backendIds.toSortedMap()}\n${origins.toSortedMap()}\n${frameOwners.toSortedMap()}\n$omitted" }, ElementFusion.fuse(new).run { "$elements\n${pageRefs.toSortedMap()}\n${backendIds.toSortedMap()}\n${origins.toSortedMap()}\n${frameOwners.toSortedMap()}\n$omitted" })
        }
        for (role in listOf("button", "Iframe", "searchbox", "x", "", "Button", "StaticText", "text", "MenuListOption", "menu", "menubar", "scrollbar", "progressbar")) assertEquals(role, OldFusion.role(role), ElementFusion.role(role))
    }

    @Test(timeout = 10_000) fun aTreeThatBitesItsTail() {
        fun node(id: String, parent: String) = ElementFusion.AxNode(id, parent, "M", 0, id.toInt(), "button", "Go", false, emptySet())
        val ax = listOf(node("1", "2"), node("2", "1"), node("3", "3"))
        val input = ElementFusion.Input(emptyList(), emptyList(), emptyMap(), listOf(ElementFusion.Frame("M", "M")), ax, emptyMap(), emptyMap(), emptySet(), 1.0, 100, 100)
        assertEquals(3, ElementFusion.candidates(input).size)
        assertEquals(setOf(1, 2), ElementFusion.subtreeIds(ax, ax[0]))
        ElementFusion.fuse(input)
    }

    @Test fun choosingAnOption() {
        val r = Random(4); val texts = listOf("Red", "red", " Red ", "", "Blue", "BLUE", "r", "Dark  blue", "1", "2", "Ré")
        repeat(60_000) {
            val all = List(r.nextInt(6)) { Triple(r.of(texts), r.of(texts), r.nextInt(4) == 0) }; val wanted = r.of(texts)
            assertEquals("$all $wanted", OldMatch.indexOf(all.map { OldOption(it.first, it.second, it.third) }, wanted), SelectMatch.indexOf(all.map { SelectOption(it.first, it.second, it.third) }, wanted))
        }
    }

    @Test fun typing() {
        val r = Random(5); val parts = listOf("a", "Z", "9", " ", "é", "😀", "\n", "\t", ".", "@", "हि", "abc def", "\r\n", "x".repeat(29), "x".repeat(30), "x".repeat(31))
        repeat(10_000) { val t = (0 until r.nextInt(7)).joinToString("") { r.of(parts) }; assertEquals(t, OldRuns.split(t).toString(), TypingRuns.split(t).toString()) }
        for (delta in listOf(0.0, 1.0, -1.0, 53.0, 54.0, 100.0, -100.0, 636.0, 640.0, 5_000.0, -5_000.0, 0.4)) {
            assertEquals("$delta", OldPace.Instant.notches(delta).toString(), InputPacing.Instant.notches(delta).toString())
            val old = OldPace.human(Random(1)).notches(delta); val new = InputPacing.human(Random(1)).notches(delta)
            assertEquals("$delta", old.sum(), new.sum(), 0.01); assertEquals("$delta", old.size, new.size)
        }
        for (seed in 0 until 500) {
            val q = Random(seed); val from = q.nextDouble(800.0) to q.nextDouble(800.0); val to = q.nextDouble(800.0) to q.nextDouble(800.0)
            assertEquals(OldPace.Instant.path(from, to).toString(), InputPacing.Instant.path(from, to).toString())
            val a = OldPace.human(Random(seed)).path(from, to); val b = InputPacing.human(Random(seed)).path(from, to)
            assertEquals(a.last(), b.last()); assertEquals(true, b.size in 4..9 && a.size in 4..9)
        }
    }
}
