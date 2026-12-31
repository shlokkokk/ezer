package com.shlok.ezer.core.safety.gate

import com.shlok.ezer.core.screen.uistate.UiElement

internal fun center(e: UiElement): Pair<Int, Int>? =
    if (e.bounds.size != 4) null else (e.bounds[0] + e.bounds[2]) / 2 to (e.bounds[1] + e.bounds[3]) / 2

internal fun contains(e: UiElement, x: Int, y: Int) =
    e.bounds.size == 4 && x in e.bounds[0]..e.bounds[2] && y in e.bounds[1]..e.bounds[3]

internal fun inside(child: UiElement, parent: UiElement): Boolean {
    val c = child.bounds; val p = parent.bounds
    return c.size == 4 && p.size == 4 && c[0] >= p[0] && c[1] >= p[1] && c[2] <= p[2] && c[3] <= p[3]
}

internal fun height(e: UiElement) = if (e.bounds.size != 4) 0 else e.bounds[3] - e.bounds[1]

internal fun width(e: UiElement) = if (e.bounds.size != 4) 0 else e.bounds[2] - e.bounds[0]

internal fun area(e: UiElement): Long =
    if (e.bounds.size != 4) Long.MAX_VALUE else (e.bounds[2] - e.bounds[0]).toLong() * (e.bounds[3] - e.bounds[1])
