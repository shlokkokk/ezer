package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.VisibleTextLine

enum class TreeQuality(val wire: String) { Adequate("adequate"), Partial("partial"), Unusable("unusable"), Protected("protected") }

/** How well an app tells what is on its screen. No [quality]: only the picture can say. */
data class TreeCheck(val quality: TreeQuality?, val reason: String? = null) {
    val poor: Boolean get() = quality == TreeQuality.Partial || quality == TreeQuality.Unusable
}

object TreeAdequacy {
    private const val ENOUGH_NAMED = 6
    private const val RICH_NAMED = 20
    /** Of the whole screen. */
    private const val BLIND_AREA = 0.2
    private const val NAMED_INSIDE = 3
    private const val MISSING_LINES = 3
    private const val FEW = 3
    private const val APPLICATION = "application"
    private const val SCREEN = 999.0 * 999.0

    fun ofTree(s: ScreenSnapshot): TreeCheck {
        val named = s.elements.filter { it.name.isNotBlank() }
        val controls = s.elements.filter { it.clickable || it.editable }
        val nameless = controls.count { it.name.isBlank() && it.placeholder.isNullOrBlank() }
        return when {
            s.protected -> TreeCheck(TreeQuality.Protected)
            s.unreadableApp != null && s.elements.none { it.meaningful } -> TreeCheck(TreeQuality.Unusable, "unreadable_window")
            // Nothing is open, so nothing is missing.
            !s.hasWindow && s.web == null -> TreeCheck(TreeQuality.Adequate)
            s.elements.isEmpty() -> TreeCheck(TreeQuality.Unusable, "empty_elements")
            named.size < RICH_NAMED && mostlyNameless(nameless, controls.size) -> TreeCheck(if (named.isEmpty()) TreeQuality.Unusable else TreeQuality.Partial, "unlabeled_controls")
            named.isEmpty() -> TreeCheck(TreeQuality.Unusable, "no_text")
            named.size < ENOUGH_NAMED || blind(s, named) -> TreeCheck(null)
            else -> TreeCheck(TreeQuality.Adequate)
        }
    }

    /** One or two pictures without a name are nothing special, unless there is nothing else to press. */
    private fun mostlyNameless(nameless: Int, controls: Int) = nameless > 0 && (nameless == controls || nameless >= FEW && nameless * 3 >= controls * 2)

    /** Decides what [check] left open, once the picture was read. [missing]: the lines only the picture shows, null when it could not be read. */
    fun withText(check: TreeCheck, missing: List<VisibleTextLine>?): TreeCheck = when {
        check.quality != null || missing == null -> check
        missing.size >= MISSING_LINES -> TreeCheck(TreeQuality.Partial, "text_outside_tree")
        else -> TreeCheck(TreeQuality.Adequate)
    }

    /** A large part of the app that says nothing about what it shows, such as a drawing or a game. */
    private fun blind(s: ScreenSnapshot, named: List<UiElement>): Boolean {
        fun quiet(n: UiTreeNode): Boolean = n.text.isNullOrBlank() && n.description.isNullOrBlank() && n.hintText.isNullOrBlank() && n.children.all(::quiet)
        fun search(n: UiTreeNode): Boolean {
            val b = n.bounds
            if (b.size == 4 && (b[2] - b[0]).toDouble() * (b[3] - b[1]) / SCREEN >= BLIND_AREA && quiet(n) && named.count { it.middleIn(b) } < NAMED_INSIDE) return true
            return n.children.any(::search)
        }
        return s.windows.filter { it.type == APPLICATION }.any { w -> w.nodes.any(::search) }
    }

    private fun UiElement.middleIn(b: List<Int>) = bounds.size == 4 && (bounds[0] + bounds[2]) / 2 in b[0]..b[2] && (bounds[1] + bounds[3]) / 2 in b[1]..b[3]
}
