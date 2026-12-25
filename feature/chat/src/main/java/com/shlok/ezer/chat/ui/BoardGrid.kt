package com.shlok.ezer.chat.ui

/** So many features stand above the chats, one tap away. They are the first ones of the order. */
internal const val FAVOURITES = 4

/** Before anyone moved a tile. */
internal val DefaultBoard = listOf("calls", "plans", "mini", "files", "browser", "saved", "teach", "connect", "channels", "project")

/**
 * An order saved by the bar the tiles replaced is kept. That bar hid the calls, so until someone has arranged tiles ([arranged])
 * they still get a place above the chats.
 */
internal fun boardOrder(saved: List<String>?, keys: List<String>, arranged: Boolean = true): List<String> {
    if (saved == null) return DefaultBoard.filter { it in keys } + (keys - DefaultBoard.toSet())
    val order = normalizeNavOrder(saved, keys) - NAV_DIVIDER
    return if (!arranged && order.indexOf("calls") >= FAVOURITES) moveNav(order, "calls", 0) else order
}

internal fun boardSaved(order: List<String>): List<String> = order + NAV_DIVIDER

/** Two tiles beside each other, or one where the menu is narrow or the text large. */
internal fun boardColumns(width: Float, fontScale: Float): Int = if (width / 2 >= 124f * fontScale.coerceAtLeast(1f)) 2 else 1

/** Where the feature at a place of the order lies. [group] is 0 for the favourites, which are tiles, and 1 for the others, which are rows. */
internal data class BoardSlot(val group: Int, val row: Int, val column: Int, val span: Int)

/** The last tile fills its row, so there is never a hole. */
internal fun boardSlots(count: Int, columns: Int): List<BoardSlot> {
    val tiles = minOf(count, FAVOURITES)
    return List(count) { i ->
        if (i >= tiles) BoardSlot(1, i - tiles, 0, columns)
        else BoardSlot(0, i / columns, i % columns, if (i == tiles - 1) columns - i % columns else 1)
    }
}

/** What the board measures. Above each group is a line with its name, [label] high. */
internal class BoardSize(val cellWidth: Float, val tile: Float, val row: Float, val label: Float) {
    fun height(slot: BoardSlot): Float = if (slot.group == 0) tile else row

    fun top(slot: BoardSlot, slots: List<BoardSlot>): Float =
        if (slot.group == 0) label + slot.row * tile
        else label + (slots.last { it.group == 0 }.row + 1) * tile + label + slot.row * row

    fun height(slots: List<BoardSlot>): Float = slots.lastOrNull()?.let { top(it, slots) + height(it) } ?: 0f

    /** The place in the order that lies at [x], [y]. Null on a name and beside the tiles. */
    fun at(x: Float, y: Float, slots: List<BoardSlot>): Int? = slots.indexOfFirst {
        val left = it.column * cellWidth
        val top = top(it, slots)
        x >= left && x < left + it.span * cellWidth && y >= top && y < top + height(it)
    }.takeIf { it >= 0 }
}

/** How far to scroll in a frame for a tile held at [y] of a page [height] high: faster the closer it comes to an [edge]. */
internal fun edgeScroll(y: Float, height: Float, edge: Float, fastest: Float): Float = when {
    edge <= 0f || height < edge * 2 -> 0f
    y < edge -> -fastest * ((edge - y) / edge).coerceIn(0f, 1f)
    y > height - edge -> fastest * ((y - (height - edge)) / edge).coerceIn(0f, 1f)
    else -> 0f
}
