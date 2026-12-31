package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import kotlin.math.hypot

/** An element by what it says. [field]: only input boxes count, by their placeholder too. */
data class ElementQuery(val text: String, val role: String? = null, val field: Boolean = false)

sealed interface DescribedMatch {
    /** [exact]: the text is the whole label. */
    data class Found(val element: UiElement, val exact: Boolean) : DescribedMatch
    data class Ambiguous(val candidates: List<UiElement>) : DescribedMatch
    data object None : DescribedMatch
}

object DescribedTarget {
    fun match(elements: List<UiElement>, q: ElementQuery): DescribedMatch {
        val wanted = plain(q.text).ifEmpty { return DescribedMatch.None }
        val pool = elements.filter { (!q.field || it.editable) && (q.role == null || plain(it.role) == plain(q.role)) }
        fun saying(test: (String) -> Boolean) = pool.filter { e -> labels(e).any(test) }
        saying { it == wanted }.takeIf { it.isNotEmpty() }?.let { return oneOf(it, q.field, exact = true) }
        saying { it.startsWith(wanted) }.takeIf { it.isNotEmpty() }?.let { return oneOf(it, q.field, exact = false) }
        return oneOf(saying { wanted in it }.filter { usable(it, q.field) }, q.field, exact = false)
    }

    /** Of several, the only one that can be used now is meant. */
    private fun oneOf(found: List<UiElement>, field: Boolean, exact: Boolean): DescribedMatch {
        val (ready, rest) = found.partition { usable(it, field) }
        val one = ready.singleOrNull() ?: found.singleOrNull()
        return if (one != null) DescribedMatch.Found(one, exact) else if (found.isEmpty()) DescribedMatch.None else DescribedMatch.Ambiguous(ready + rest)
    }

    fun usable(e: UiElement, field: Boolean): Boolean = UiStates.DISABLED !in e.states && (e.editable || !field && e.clickable)

    /** The text closest to [e], to tell it from its twins. */
    fun neighbour(e: UiElement, elements: List<UiElement>): String? = elements
        .filter { it !== e && it.name.isNotBlank() && plain(it.name) != plain(e.name) && !it.secret }
        .minByOrNull { hypot((it.centerX - e.centerX).toDouble(), (it.centerY - e.centerY).toDouble()) }?.name

    private fun labels(e: UiElement) = listOfNotNull(e.name, e.placeholder?.takeIf { e.editable }).map(::plain).filter { it.isNotEmpty() }

    private fun plain(s: String) = s.trim().replace(SPACES, " ").lowercase()

    private val SPACES = Regex("\\s+")
}
