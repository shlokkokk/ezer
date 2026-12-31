package com.shlok.ezer.core.engine.screen.user

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.screen.TreeAdequacy
import com.shlok.ezer.core.engine.screen.TreeQuality
import com.shlok.ezer.core.engine.screen.VisibleText
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import kotlin.math.roundToInt

/** The text of a screen the user sent, from top to bottom. */
object UserScreenText {
    const val MAX_LINES: Int = 120
    const val MAX_CHARS: Int = 200
    /** Lines whose middles are this near stand in one row. */
    private const val ROW = 12
    /** The same text this near is the same line. */
    private const val SAME = 20

    /** Whether the elements tell so little that the picture has to be read. */
    fun needsOcr(s: ScreenSnapshot): Boolean = TreeAdequacy.ofTree(s).quality !in setOf(TreeQuality.Adequate, TreeQuality.Protected)

    /** The lines, and whether some were read from the picture. Of those only what is between [top] and [bottom]: the picture shows the bars of the system too. Never what stands in a secret field. */
    fun lines(s: ScreenSnapshot, ocr: List<VisibleTextLine>?, top: Int = 0, bottom: Int = 999): Pair<List<ScreenLine>, Boolean> {
        val named = s.elements.filter { !it.secret && it.name.isNotBlank() && it.bounds.size == 4 }
        val own = named.filterNot { joinsChildren(it, named) }.map { ScreenLine(clip(it.name), part(it.centerX, s.width), part(it.centerY, s.height)) }
        val read = ocr?.let { VisibleText.missing(s, VisibleText.legible(it)) }.orEmpty().filter { it.bounds.size == 4 }.map { ScreenLine(clip(it.text), (it.bounds[0] + it.bounds[2]) / 2, (it.bounds[1] + it.bounds[3]) / 2) }.filter { it.y in top..bottom }
        fun inside(l: ScreenLine) = l.x in 0..999 && l.y in 0..999 && l.text.isNotEmpty()
        val all = (own + read).filter(::inside).distinctBy { Triple(it.text, it.x / SAME, it.y / SAME) }.sortedWith(compareBy({ it.y / ROW }, { it.x })).take(MAX_LINES)
        return all to read.any(::inside)
    }

    /** A place in pixels as 0 to 999. */
    internal fun part(v: Int, size: Int): Int = (v * 999.0 / (size - 1).coerceAtLeast(1)).roundToInt()

    internal fun clip(text: String): String = text.replace('\n', ' ').trim().let { if (it.length > MAX_CHARS) it.takeWhole(MAX_CHARS) + "\u2026" else it }

    /** Whether the name of [e] is nothing but the names of what it holds. */
    private fun joinsChildren(e: UiElement, all: List<UiElement>): Boolean {
        val inner = all.filter { it !== e && area(it.bounds) < area(e.bounds) && holds(e.bounds, it.bounds) }
        if (inner.isEmpty()) return false
        var left = e.name
        for (name in inner.map { it.name }.sortedByDescending { it.length }) left = left.replace(name, "")
        return left.none(Char::isLetterOrDigit)
    }

    private fun holds(a: List<Int>, b: List<Int>) = b[0] >= a[0] && b[1] >= a[1] && b[2] <= a[2] && b[3] <= a[3]

    private fun area(b: List<Int>) = (b[2] - b[0]).toLong() * (b[3] - b[1])
}

/** A text of the screen as the system hands it to the assistant, in pixels. */
data class AssistText(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val secret: Boolean = false)

object AssistScreenText {
    /** As [UserScreenText.lines]. Where the system gives nothing, what was read from the picture. */
    fun lines(texts: List<AssistText>, width: Int, height: Int, ocr: List<VisibleTextLine>? = null): Pair<List<ScreenLine>, Boolean> {
        val elements = texts.filter { (it.left + it.right) / 2 in 0 until width && (it.top + it.bottom) / 2 in 0 until height }.map { t ->
            UiElement("", "", t.text, (t.left + t.right) / 2, (t.top + t.bottom) / 2, listOf(t.left to width, t.top to height, t.right to width, t.bottom to height).map { (v, size) -> UserScreenText.part(v, size).coerceIn(0, 999) }, null, false, false, false, secret = t.secret)
        }
        return UserScreenText.lines(ScreenSnapshot("assist", null, elements, width, height), ocr)
    }
}
