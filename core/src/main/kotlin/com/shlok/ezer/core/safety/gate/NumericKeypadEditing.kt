package com.shlok.ezer.core.safety.gate

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import kotlin.math.abs

internal object NumericKeypadEditing {
    private val keyNames = (0..9).map(Int::toString) + "."
    private val backspaceNames = setOf("backspace", "delete", "del", "erase")
    private val confirmNames = setOf("ok", "confirm", "done", "enter")
    private val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))

    
    private const val ALIGN = 30
    
    private const val MIN_COLUMN_GAP = 60
    
    private val ROW_GAP = 30..200
    
    private const val KEYPAD_MIN_TOP = 500
    private const val KEYPAD_MAX_HEIGHT = 500
    
    private const val MAX_KEY_WIDTH_RATIO = 2
    private const val MAX_KEY_HEIGHT_RATIO = 3

    fun edits(target: UiElement, screen: ScreenSnapshot): Boolean {
        if (screen.changedDuringRead || screen.protected || !screen.hasWindow) return false
        val targetName = name(target)
        if (targetName !in backspaceNames && targetName !in confirmNames) return false
        if (!validButton(target)) return false
        if (target.resourceId?.let(IrreversibleDetector::matchResource) != null) return false
        val keys = screen.elements.filter { validButton(it) && name(it) in keyNames }
            .groupBy(::name)
        if (keyNames.any { keys[it]?.size != 1 }) return false
        val digits = keyNames.associateWith { keys.getValue(it).single() }
        val columns = rows.first().map { x(digits.getValue(it)) }
        val rowY = rows.map { row -> row.map { y(digits.getValue(it)) }.average().toInt() }
        if (columns.zipWithNext().any { (left, right) -> right - left < MIN_COLUMN_GAP }) return false
        if (rowY.zipWithNext().any { (top, bottom) -> bottom - top !in ROW_GAP }) return false
        for ((rowIndex, row) in rows.withIndex()) {
            for ((column, key) in row.withIndex()) {
                val element = digits.getValue(key)
                if (abs(x(element) - columns[column]) > ALIGN || abs(y(element) - rowY[rowIndex]) > ALIGN) return false
            }
        }
        val zero = digits.getValue("0")
        val dot = digits.getValue(".")
        if (abs(x(zero) - columns[1]) > ALIGN || abs(x(dot) - columns[0]) > ALIGN) return false
        if (abs(y(zero) - y(dot)) > ALIGN || y(zero) - rowY.last() !in ROW_GAP) return false
        val keypadTop = digits.values.minOf { it.bounds[1] }
        if (keypadTop < KEYPAD_MIN_TOP || digits.values.maxOf { it.bounds[3] } - keypadTop > KEYPAD_MAX_HEIGHT) return false

        val rightEdge = digits.values.maxOf { it.bounds[2] }
        val maxWidth = digits.values.maxOf { it.bounds[2] - it.bounds[0] }
        val maxHeight = digits.values.maxOf { it.bounds[3] - it.bounds[1] }
        if (target.bounds[0] < rightEdge || target.bounds[2] - target.bounds[0] > maxWidth * MAX_KEY_WIDTH_RATIO) return false
        if (target.bounds[3] - target.bounds[1] > maxHeight * MAX_KEY_HEIGHT_RATIO) return false

        val upperRows = (rowY.first() - ALIGN)..(rowY[1] + ALIGN)
        if (targetName in backspaceNames) return y(target) in upperRows
        if (y(target) !in (rowY.last() - ALIGN)..(y(zero) + ALIGN)) return false
        if (screen.elements.none { editingNumber(it, keypadTop) }) return false
        if (IrreversibleDetector.paymentPage(screen) != null) return false
        return screen.elements.none {
            it !== target && !(name(it) in backspaceNames && validButton(it) &&
                it.resourceId?.let(IrreversibleDetector::matchResource) == null &&
                it.bounds[0] >= rightEdge && y(it) in upperRows) &&
                (IrreversibleDetector.matchName(it.name) != null ||
                    it.resourceId?.let(IrreversibleDetector::matchResource) != null)
        }
    }

    
    private fun editingNumber(e: UiElement, keypadTop: Int): Boolean =
        e.bounds.size == 4 && e.bounds[3] < keypadTop && !e.secret &&
            (e.focused || e.editable || e.name.any(Char::isDigit))

    private fun validButton(element: UiElement): Boolean = element.clickable && !element.editable &&
        UiStates.DISABLED !in element.states &&
        element.bounds.size == 4 && element.bounds[0] in 0..998 && element.bounds[1] in 0..998 &&
        element.bounds[2] in (element.bounds[0] + 1)..999 &&
        element.bounds[3] in (element.bounds[1] + 1)..999

    private fun name(element: UiElement): String = element.name.filterNot(Char::isWhitespace).lowercase()
    private fun x(element: UiElement): Int = (element.bounds[0] + element.bounds[2]) / 2
    private fun y(element: UiElement): Int = (element.bounds[1] + element.bounds[3]) / 2
}
