package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.screen.uistate.UiElement

private fun left(e: UiElement): Int = e.bounds.getOrElse(0) { e.centerX }
private fun top(e: UiElement): Int = e.bounds.getOrElse(1) { e.centerY }
private fun right(e: UiElement): Int = e.bounds.getOrElse(2) { e.centerX }
private fun bottom(e: UiElement): Int = e.bounds.getOrElse(3) { e.centerY }

fun center(e: UiElement): Pair<Int, Int> = e.centerX to e.centerY

fun contains(e: UiElement, x: Int, y: Int): Boolean {
    if (e.bounds.size < 4) return e.centerX == x && e.centerY == y
    return x in left(e)..right(e) && y in top(e)..bottom(e)
}

fun inside(inner: UiElement, outer: UiElement): Boolean {
    if (inner.bounds.size < 4 || outer.bounds.size < 4) return contains(outer, inner.centerX, inner.centerY)
    return left(inner) >= left(outer) && top(inner) >= top(outer) &&
        right(inner) <= right(outer) && bottom(inner) <= bottom(outer)
}

fun height(e: UiElement): Int = if (e.bounds.size < 4) 0 else (bottom(e) - top(e)).coerceAtLeast(0)

fun width(e: UiElement): Int = if (e.bounds.size < 4) 0 else (right(e) - left(e)).coerceAtLeast(0)

fun area(e: UiElement): Long = width(e).toLong() * height(e).toLong()
