package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.safety.gate.height
import com.shlok.ezer.core.safety.gate.width
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import kotlin.math.abs

/**
 * Knows the "OK" and "Delete" beside the digits of an app's own number pad. They change a number that is being typed; nothing is confirmed
 * or removed. Any doubt about the pad or the page speaks against it.
 */
internal object NumericKeypadEditing {
    private val ERASES = setOf("backspace", "delete", "del", "erase")
    private val CLOSES = setOf("ok", "confirm", "done", "enter")
    private const val KEYS = "123456789.0"

    private const val TOLERANCE = 30
    private const val COLUMN_STEP = 60
    private val ROW_STEP = 30..200
    private const val LOWER_HALF = 500
    private const val PAD_HEIGHT = 500

    fun edits(target: UiElement, screen: ScreenSnapshot): Boolean {
        if (screen.changedDuringRead || screen.protected || !screen.hasWindow) return false
        val erases = word(target) in ERASES
        if (!erases && word(target) !in CLOSES || !plainButton(target)) return false
        val pad = Pad.of(screen) ?: return false
        if (!pad.hasBeside(target)) return false
        if (erases) return pad.inUpperRows(target)
        if (!pad.inLowerRows(target) || screen.elements.none(pad::isTypedInto) || IrreversibleDetector.paymentPage(screen) != null) return false
        // "OK" could belong to anything else on the page that acts.
        return screen.elements.all { e ->
            e === target || word(e) in ERASES && plainButton(e) && e.bounds[0] >= pad.right && pad.inUpperRows(e) ||
                IrreversibleDetector.matchName(e.name) == null && !named(e)
        }
    }

    /** Digits in three columns and four rows, the last with the point and the zero. */
    private class Pad(private val keys: List<UiElement>) {
        val right = keys.maxOf { it.bounds[2] }
        private val top = keys.minOf { it.bounds[1] }
        private val rows = keys.take(9).chunked(3).map { row -> row.map(::y).average().toInt() }
        private val zero = keys.last()
        private val columns = keys.take(3).map(::x)

        private fun isRegular(): Boolean {
            val point = keys[9]
            return columns.zipWithNext().all { (a, b) -> b - a >= COLUMN_STEP } && (rows + y(zero)).zipWithNext().all { (a, b) -> b - a in ROW_STEP } &&
                keys.take(9).withIndex().all { (i, k) -> close(x(k), columns[i % 3]) && close(y(k), rows[i / 3]) } &&
                close(x(point), columns[0]) && close(x(zero), columns[1]) && close(y(point), y(zero)) &&
                top >= LOWER_HALF && keys.maxOf { it.bounds[3] } - top <= PAD_HEIGHT
        }

        /** To the right of the digits and not much bigger than they are. */
        fun hasBeside(e: UiElement) = e.bounds[0] >= right && width(e) <= keys.maxOf(::width) * 2 && height(e) <= keys.maxOf(::height) * 3
        fun inUpperRows(e: UiElement) = y(e) in rows[0] - TOLERANCE..rows[1] + TOLERANCE
        fun inLowerRows(e: UiElement) = y(e) in rows[2] - TOLERANCE..y(zero) + TOLERANCE
        fun isTypedInto(e: UiElement) = e.bounds.size == 4 && e.bounds[3] < top && !e.secret && (e.focused || e.editable || e.name.any(Char::isDigit))

        companion object {
            /** Null when a key is missing or there twice. */
            fun of(screen: ScreenSnapshot): Pad? {
                val buttons = screen.elements.filter(::isButton).groupBy(::word)
                return Pad(KEYS.map { buttons[it.toString()]?.singleOrNull() ?: return null }).takeIf { it.isRegular() }
            }
        }
    }

    private fun isButton(e: UiElement): Boolean = e.clickable && !e.editable && UiStates.DISABLED !in e.states && e.bounds.size == 4 &&
        e.bounds[0] >= 0 && e.bounds[1] >= 0 && e.bounds[2] in e.bounds[0] + 1..999 && e.bounds[3] in e.bounds[1] + 1..999

    private fun plainButton(e: UiElement) = isButton(e) && !named(e)
    private fun named(e: UiElement) = e.resourceId?.let(ResourceNames::action) != null
    private fun close(a: Int, b: Int) = abs(a - b) <= TOLERANCE
    private fun word(e: UiElement) = e.name.filterNot(Char::isWhitespace).lowercase()
    private fun x(e: UiElement) = (e.bounds[0] + e.bounds[2]) / 2
    private fun y(e: UiElement) = (e.bounds[1] + e.bounds[3]) / 2
}
