package com.shlok.ezer.chat.ui

/** Where a tile lies: its row, the column it begins in and how many columns it covers. */
internal data class BoardCell(val key: String, val row: Int, val column: Int, val span: Int)

/** Four small tiles in a row, or two where the menu is narrow or the text large. */
internal fun boardColumns(width: Float, fontScale: Float): Int = if (width / 4 >= 68f * fontScale.coerceAtLeast(1f)) 4 else 2

/** Before anyone moved a tile. The first two are wide. */
internal val DefaultBoard = listOf("calls", "plans", "mini", "files", "browser", "saved", "teach", "connect", "channels", "project")
internal val DefaultWide = setOf("calls", "plans")

/** An order saved by the bar the tiles replaced is kept. */
internal fun boardOrder(saved: List<String>?, keys: List<String>): List<String> =
    if (saved == null) DefaultBoard.filter { it in keys } + (keys - DefaultBoard.toSet()) else normalizeNavOrder(saved, keys) - NAV_DIVIDER

internal fun boardSaved(order: List<String>): List<String> = order + NAV_DIVIDER

/** Row after row in this order. A tile that does not fit begins the next row, and the one before it grows, so there is never a hole. */
internal fun boardCells(order: List<String>, wide: Set<String>, columns: Int): List<BoardCell> {
    val rows = mutableListOf(mutableListOf<BoardCell>())
    var used = 0
    fun fill() {
        val last = rows.last().removeLastOrNull() ?: return
        rows.last() += last.copy(span = columns - last.column)
    }
    for (key in order) {
        val span = if (key in wide) 2 else 1
        if (used + span > columns) {
            fill()
            rows += mutableListOf<BoardCell>()
            used = 0
        }
        rows.last() += BoardCell(key, rows.size - 1, used, span)
        used += span
    }
    fill()
    return rows.flatten()
}

/** The tile at [x], [y], null beside them. */
internal fun boardHit(x: Float, y: Float, cellWidth: Float, cellHeight: Float, cells: List<BoardCell>): String? {
    if (x < 0f || y < 0f || cellWidth <= 0f || cellHeight <= 0f) return null
    val column = (x / cellWidth).toInt()
    val row = (y / cellHeight).toInt()
    return cells.firstOrNull { it.row == row && column >= it.column && column < it.column + it.span }?.key
}

/**
 * A tile on its way over the others. It takes the place of a tile only when the finger comes onto it, not while it stays there:
 * tiles of different size would otherwise swap forever under a finger that is still.
 */
internal class BoardDrag(private val key: String) {
    private var over: String? = key

    /** The new order, or null when nothing moves. */
    fun at(x: Float, y: Float, cellWidth: Float, cellHeight: Float, order: List<String>, wide: Set<String>, columns: Int): List<String>? {
        val hit = boardHit(x, y, cellWidth, cellHeight, boardCells(order, wide, columns))
        if (hit == null || hit == over) return null
        over = hit
        if (hit == key) return null
        val moved = moveNav(order, key, order.indexOf(hit))
        over = boardHit(x, y, cellWidth, cellHeight, boardCells(moved, wide, columns))
        return moved
    }
}
