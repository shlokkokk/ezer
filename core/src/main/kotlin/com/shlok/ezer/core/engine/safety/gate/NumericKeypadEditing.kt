package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import kotlin.math.abs

/**
 * Recognises the OK, Confirm, Done, Enter, and Delete keys belonging to an on-screen numeric keypad
 * editing an amount/number above the pad (section 4.2 of the safety spec).
 */
object NumericKeypadEditing {
    private val PAD_KEYS = setOf("ok", "okay", "confirm", "done", "enter", "delete", "del", "erase", "backspace", "clear", "←", "⌫", "×")
    private val DIGIT_LABELS = setOf("0", "1", "2", "3", "4", "5", "6", "7", "8", "9", ".")

    private const val PAD_MIN_TOP = 500
    private const val PAD_MAX_HEIGHT = 500
    private const val ALIGN_TOL = 30
    private const val MIN_COL_GAP = 60
    private const val MIN_ROW_GAP = 30
    private const val MAX_ROW_GAP = 200

    fun edits(el: UiElement, snapshot: ScreenSnapshot): Boolean {
        if (snapshot.changedDuringRead || snapshot.protected) return false
        if (IrreversibleDetector.paymentPage(snapshot) != null) return false

        val label = LabelText.plain(el.name)
        val isPadKey = label in PAD_KEYS || el.resourceId?.let {
            val tail = it.substringAfterLast('/').substringAfterLast(':').lowercase()
            tail in setOf("del", "delete", "backspace", "erase", "btn_ok", "key_enter", "btn_done", "key_done")
        } == true
        if (!isPadKey) return false

        val working = snapshot.elements.filter { it.clickable && UiStates.DISABLED !in it.states }
        val digits = mutableMapOf<String, MutableList<UiElement>>()
        for (e in working) {
            val k = e.name.trim()
            if (k in DIGIT_LABELS) digits.getOrPut(k) { mutableListOf() }.add(e)
        }
        // Each digit 0..9 and "." must appear exactly once.
        if (DIGIT_LABELS.any { digits[it]?.size != 1 }) return false
        val padMap = digits.mapValues { it.value.single() }
        val padEls = padMap.values.toList()

        val padTop = padEls.minOf { if (it.bounds.size > 1) it.bounds[1] else it.centerY }
        val padBottom = padEls.maxOf { if (it.bounds.size > 3) it.bounds[3] else it.centerY }
        val padRight = padEls.maxOf { if (it.bounds.size > 2) it.bounds[2] else it.centerX }
        if (padTop < PAD_MIN_TOP || (padBottom - padTop) > PAD_MAX_HEIGHT) return false

        if (!isUsualGrid(padMap)) return false

        // Key must stand to the right of the keypad and not be oversized.
        val avgW = padEls.map(::width).filter { it > 0 }.average().takeIf { !it.isNaN() } ?: return false
        val avgH = padEls.map(::height).filter { it > 0 }.average().takeIf { !it.isNaN() } ?: return false
        val keyLeft = el.bounds.getOrElse(0) { el.centerX }
        if (keyLeft < padRight - ALIGN_TOL) return false
        if (width(el) > avgW * 2.0 + 1.0 || height(el) > avgH * 3.0 + 1.0) return false

        // A number must be being edited above the keypad.
        val hasNumberAbove = snapshot.elements.any { e ->
            e.centerY < padTop && (e.editable || e.focused) && e.name.any(Char::isDigit)
        }
        if (!hasNumberAbove) return false

        // No other element outside the keypad may be a hit.
        val padSet = padEls.toSet()
        for (other in snapshot.elements) {
            if (other == el || other in padSet) continue
            if (other.name.isBlank()) continue
            val act = IrreversibleDetector.matchName(other.name, null, null)
            if (act != null && act != IrrevAction.other) return false
        }
        return true
    }

    private fun isUsualGrid(m: Map<String, UiElement>): Boolean {
        val rows = listOf(
            listOf(m.getValue("1"), m.getValue("2"), m.getValue("3")),
            listOf(m.getValue("4"), m.getValue("5"), m.getValue("6")),
            listOf(m.getValue("7"), m.getValue("8"), m.getValue("9")),
        )
        // Each row horizontally aligned with adequate column spacing.
        for (row in rows) {
            val ys = row.map { it.centerY }
            if (ys.max() - ys.min() > ALIGN_TOL) return false
            if (row[1].centerX - row[0].centerX < MIN_COL_GAP) return false
            if (row[2].centerX - row[1].centerX < MIN_COL_GAP) return false
        }
        // Columns aligned and vertical gaps within bounds.
        val rowYs = rows.map { it[0].centerY } + listOf(m.getValue("0").centerY)
        for (i in 0 until rowYs.lastIndex) {
            val gap = rowYs[i + 1] - rowYs[i]
            if (gap !in MIN_ROW_GAP..MAX_ROW_GAP) return false
        }
        for (col in 0..2) {
            val xs = rows.map { it[col].centerX }
            if (xs.max() - xs.min() > ALIGN_TOL) return false
        }
        // "." aligns with row 4 (near 0)
        val zero = m.getValue("0")
        val dot = m.getValue(".")
        return abs(zero.centerY - dot.centerY) <= ALIGN_TOL
    }
}
