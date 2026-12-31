package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.Selector
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement

/** What a page and an element are recognized by next time: only words that will still be there, and nothing out of a list. */
object Landmarks {
    /** So many of them are kept for one page. */
    const val PER_PAGE = 3
    private const val LONGEST = 24
    private const val CHANGING = "¥$€£%"
    private val LISTS = setOf("list", "grid", "recycler", "scroll")

    /** Prices, times and counters are different tomorrow, and a long text is content. */
    fun lasting(text: String): Boolean = text.trim().let { t -> t.length in 1..LONGEST && t.none { it in '0'..'9' || it in CHANGING } }

    /** The lasting words of a page, those of elements with an id first. */
    fun of(screen: ScreenSnapshot): List<String> {
        val (lists, others) = screen.elements.partition(::isList)
        val named = others.filter { e -> !e.editable && lasting(e.name) && lists.none { e.isInside(it) } }
        val (withId, without) = named.partition { it.resourceId != null }
        return (withId + without).map { it.name.trim() }.distinct()
    }

    /** The page before a step. What the step is done on is told apart. */
    fun before(screen: ScreenSnapshot?, target: UiElement?): Anchors {
        if (screen == null) return Anchors(null, emptyList())
        return Anchors(screen.packageName, (of(screen) - setOfNotNull(target?.name?.trim())).take(PER_PAGE))
    }

    /** What a step brought up. */
    fun after(before: ScreenSnapshot?, now: ScreenSnapshot): Anchors =
        Anchors(now.packageName, (of(now) - before?.let(::of).orEmpty().toSet()).take(PER_PAGE))

    fun selector(screen: ScreenSnapshot, element: UiElement): Selector {
        val name = nameToKeep(element)
        fun alike(e: UiElement) = e.role == element.role && e.resourceId == element.resourceId && (name.isEmpty() || e.name.trim() == name)
        val alike = screen.elements.filter(::alike)
        return Selector(element.role, name, element.resourceId, element.bounds, alike.takeWhile { it !== element }.size, uniqueAtRecord = alike.size == 1)
    }

    /** What stands in a field is what somebody typed. Only its hint is a name. */
    fun nameToKeep(e: UiElement): String = if ((!e.editable || e.hint) && lasting(e.name)) e.name.trim() else ""

    /** The smallest element at that spot. Of two that are the same size, the one that can be tapped. */
    fun at(screen: ScreenSnapshot, x: Int, y: Int): UiElement? = screen.elements
        .filter { e -> e.bounds.size == 4 && x in e.bounds[0]..e.bounds[2] && y in e.bounds[1]..e.bounds[3] }
        .minWithOrNull(compareBy({ it.area() }, { !it.clickable }))

    private fun isList(e: UiElement) = e.scrollable || e.role.lowercase() in LISTS
    private fun UiElement.area() = (bounds[2] - bounds[0]).toLong() * (bounds[3] - bounds[1])
    private fun UiElement.isInside(box: UiElement) = bounds.size == 4 && box.bounds.size == 4 &&
        bounds[0] >= box.bounds[0] && bounds[1] >= box.bounds[1] && bounds[2] <= box.bounds[2] && bounds[3] <= box.bounds[3]
}
