package com.shlok.ezer.core.engine.screen

import kotlin.math.hypot

/** An element may be this far from where it was, as a share of the short side of the screen, and still be the same one. */
const val RELOCATE_MAX_SHIFT: Double = 0.15

/** Within this share of the short side it has not moved at all. */
const val SAME_SPOT_SHIFT: Double = 0.02

/** What an element can be found by again. [context]: the text before it. [inList]: it sits in something that scrolls. */
data class ElementLocator(
    val role: String, val name: String, val resourceId: String?, val centerX: Int, val centerY: Int, val context: String?, val hint: Boolean = false, val inList: Boolean = false,
) {
    internal val named: Boolean get() = name.isNotBlank() || !resourceId.isNullOrBlank()
    internal val key: Triple<String, String, String?> get() = Triple(role, name, resourceId)
    internal fun shiftTo(other: ElementLocator): Double = hypot((other.centerX - centerX).toDouble(), (other.centerY - centerY).toDouble())
}

sealed interface Relocation {
    data class Found(val index: Int) : Relocation
    /** There is one like it, but somewhere else or among other things. */
    data object Moved : Relocation
    data object Ambiguous : Relocation
    data object Gone : Relocation
}

/** Where the element that was [previous] among [before] is now, among [after]. Rather lost than mistaken for another one. */
fun relocate(previous: ElementLocator, before: List<ElementLocator>, after: List<ElementLocator>, shortSide: Int): Relocation {
    val still by lazy(LazyThreadSafetyMode.NONE) { stationary(before, after, shortSide * SAME_SPOT_SHIFT) }
    return relocate(previous, before.count { it.key == previous.key } > 1, after, shortSide) { still }
}

internal fun relocate(previous: ElementLocator, wasTwice: Boolean, after: List<ElementLocator>, shortSide: Int, still: () -> Boolean): Relocation {
    if (!previous.named) return Relocation.Ambiguous
    val spot = shortSide * SAME_SPOT_SHIFT
    val same = after.indices.filter { after[it].key == previous.key }
    if (same.isEmpty()) return changedInPlace(previous, after, spot, still)
    if (wasTwice) return Relocation.Ambiguous
    val index = same.singleOrNull() ?: return Relocation.Ambiguous
    val now = after[index]
    val shift = previous.shiftTo(now)
    return when {
        shift > shortSide * RELOCATE_MAX_SHIFT -> Relocation.Moved
        now.context == previous.context || !previous.inList && shift <= spot && still() -> Relocation.Found(index)
        else -> Relocation.Moved
    }
}

/** A countdown or a hint that takes turns: another text on the same control, which only its id can prove. */
private fun changedInPlace(previous: ElementLocator, after: List<ElementLocator>, spot: Double, still: () -> Boolean): Relocation {
    if (previous.resourceId.isNullOrBlank()) return Relocation.Gone
    val index = after.indices.filter { after[it].let { e -> e.role == previous.role && e.resourceId == previous.resourceId && previous.shiftTo(e) <= spot } }.singleOrNull() ?: return Relocation.Gone
    val sameWords = previous.hint || words(previous.name) == words(after[index].name)
    return if (sameWords && still()) Relocation.Found(index) else Relocation.Gone
}

private fun words(name: String) = name.filterNot { it.isDigit() || it.isWhitespace() }

/** Whether the page as a whole stayed where it was: what can be told apart before and after is still in its place, all but a few. */
fun stationary(before: List<ElementLocator>, after: List<ElementLocator>, spot: Double): Boolean {
    val now = unique(after)
    val shifts = unique(before).mapNotNull { (key, was) -> now[key]?.let(was::shiftTo) }
    return shifts.size >= ENOUGH_SHARED && shifts.count { it <= spot } >= shifts.size * SHARE_IN_PLACE
}

private fun unique(all: List<ElementLocator>): Map<Triple<String, String, String?>, ElementLocator> =
    all.filter { it.name.isNotBlank() }.groupBy { it.key }.filterValues { it.size == 1 }.mapValues { it.value.single() }

private const val ENOUGH_SHARED = 2
private const val SHARE_IN_PLACE = 0.8
