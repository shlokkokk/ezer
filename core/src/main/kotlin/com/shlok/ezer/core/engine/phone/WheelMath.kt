package com.shlok.ezer.core.engine.phone

import kotlin.math.abs
import kotlin.math.roundToInt

/** What can be told about a picker wheel from the few values it shows. */
object WheelMath {
    data class Item(val text: String, val centerX: Int, val centerY: Int, val selected: Boolean = false, val height: Int = 0)

    fun normalize(s: String): String = s.filterNot { it.isWhitespace() }.lowercase()

    /** The number a label stands for: "09", "9 h" and "Selected, 9" are all 9. Of several numbers only one near the start is sure to be it. */
    fun number(s: String?): Int? {
        val text = normalize(s ?: return null)
        whole(text)?.let { return it }
        val all = DIGITS.findAll(text).filter { it.value.length <= MAX_DIGITS }.toList()
        return (all.firstOrNull()?.takeIf { it.range.first <= NEAR_START } ?: all.singleOrNull())?.value?.toInt()
    }

    private fun whole(text: String): Int? {
        val digits = text.removePrefix("-")
        return if (digits.length in 1..MAX_DIGITS && digits.all { it in '0'..'9' }) text.toInt() else null
    }

    /** The parts of a label. Apps put words such as "selected" next to the value. */
    fun segments(s: String): List<String> = s.split(PARTS).map(::normalize).filter { it.isNotEmpty() }

    /** The value without the words around it, if it is clear which part is the value. */
    fun clean(label: String?): String? {
        val text = label?.trim().orEmpty()
        if (text.isEmpty()) return null
        val parts = text.split(PARTS).filter { it.isNotBlank() }
        return if (parts.size < 2) text else parts.singleOrNull { number(it) != null }?.trim() ?: text
    }

    /** The target as a number, if it is nothing but a number. */
    fun numericTarget(target: String): Int? = whole(normalize(target))

    fun matches(shown: String?, target: String): Boolean {
        val want = normalize(target)
        if (shown == null || want.isEmpty()) return false
        whole(want)?.let { return number(shown) == it }
        val all = normalize(shown)
        return begins(all, want) || ends(all, want) || segments(shown).any { begins(it, want) || ends(it, want) }
    }

    /** "1 January" is no part of "11 January": a number counts only as a whole. */
    private fun begins(text: String, want: String) = text.startsWith(want) && !(want.last().isDigit() && text.getOrNull(want.length)?.isDigit() == true)
    private fun ends(text: String, want: String) = text.endsWith(want) && !(want.first().isDigit() && text.getOrNull(text.length - want.length - 1)?.isDigit() == true)

    /** After how much a wheel starts again, if it can be seen doing so. */
    fun modulus(visible: List<String>): Int? {
        val whole = ends(visible) ?: return null
        return whole.last - whole.first + stride(visible)
    }

    /** The lowest and the highest value of a wheel that is seen going from one to the other. */
    internal fun ends(visible: List<String>): IntRange? {
        val n = visible.map { number(it) ?: return null }.let { if (falling(it) == true) it.reversed() else it }
        val at = n.indices.drop(1).filter { n[it] < n[it - 1] }.singleOrNull() ?: return null
        return n[at]..n[at - 1]
    }

    /** From one value to the next. A wheel for minutes often has only every fifth. */
    private fun stride(visible: List<String>): Int {
        val n = visible.mapNotNull(::number).let { if (falling(it) == true) it.reversed() else it }
        val ups = n.zipWithNext { a, b -> b - a }.filter { it > 0 }
        val each = ups.distinct().singleOrNull()?.takeIf { it > 1 } ?: return 1
        // Two values alone may just have a gap between them, unless it is one that clocks have.
        return if ((ups.size > 1 || each in CLOCK_STRIDES) && n.all { Math.floorMod(it - n[0], each) == 0 }) each else 1
    }

    /** Whether the values get smaller from top to bottom. The step to the next one is the small one, the one from the last to the first the big one. */
    internal fun falling(n: List<Int>): Boolean? {
        val gaps = n.zipWithNext { a, b -> b - a }.filter { it != 0 }
        val step = gaps.minByOrNull { abs(it) } ?: return null
        return if (gaps.size > 1 || abs(step) == 1 || abs(step) in CLOCK_STRIDES) step < 0 else null
    }

    /** How far [target] is from [current], the short way round. */
    fun distance(current: Int, target: Int, modulus: Int?): Int {
        val straight = target - current
        if (modulus == null || modulus <= 1) return straight
        val up = Math.floorMod(straight, modulus)
        return if (up > modulus / 2) up - modulus else up
    }

    fun moved(before: String?, after: String?, modulus: Int?): Int? = distance(number(before) ?: return null, number(after) ?: return null, modulus)

    fun itemHeight(centers: List<Int>): Int? {
        val gaps = centers.sorted().zipWithNext { a, b -> b - a }.filter { it > SAME_ROW }.sorted()
        return gaps.getOrNull(gaps.size / 2)
    }

    /** The item on the middle line, or the one that says it is selected. */
    fun selectedIndex(items: List<Item>, centerY: Int, itemHeight: Int?): Int {
        items.indices.singleOrNull { items[it].selected }?.let { return it }
        val i = selected(items.map { it.centerY }, centerY, itemHeight)
        // The middle one may be missing from what the app tells. Its neighbour is not it.
        return if (i >= 0 && items[i].height > 0 && abs(items[i].centerY - centerY) * 2 > items[i].height) -1 else i
    }

    fun selected(centers: List<Int>, centerY: Int, itemHeight: Int?): Int {
        val i = centers.indices.minByOrNull { abs(centers[it] - centerY) } ?: return -1
        return if (itemHeight == null || abs(centers[i] - centerY) <= itemHeight * REACH) i else -1
    }

    /** The value that must lie between two that are shown, written as they are. */
    fun between(above: String?, below: String?): String? {
        val a = number(above) ?: return null
        val b = number(below) ?: return null
        val low = minOf(a, b); val high = maxOf(a, b)
        val value = when {
            high - low == 2 -> low + 1
            high == low -> return null
            low == 0 -> high + 1
            low == 1 -> if (high in LAST_BUT_ONE) high + 1 else 0
            low == 2 && high > 4 -> 1
            else -> return null
        }
        val old = NUMBER.find(above!!) ?: return null
        val padded = listOf(above, below!!).any { text -> DIGITS.find(text)?.value.let { it != null && it.length > 1 && it.startsWith("0") } }
        val digits = abs(value).toString().let { if (padded) it.padStart(old.value.removePrefix("-").length, '0') else it }
        return above.replaceRange(old.range, if (value < 0) "-$digits" else digits)
    }

    /** Of the items in one column, those that belong to the wheel [anchor] is on. A title or a button lies further away. */
    fun column(items: List<Item>, anchor: Int): List<Item> {
        if (anchor !in items.indices || items.size < 3) return items
        fun gap(i: Int) = items[i + 1].centerY - items[i].centerY
        val row = listOfNotNull((anchor - 1).takeIf { it >= 0 }?.let(::gap), anchor.takeIf { it < items.lastIndex }?.let(::gap)).min()
        fun even(gap: Int) = gap > row * 0.4 && gap < row * 1.8
        var from = anchor
        while (from > 0 && even(gap(from - 1))) from--
        var to = anchor
        while (to < items.lastIndex && even(gap(to))) to++
        return items.subList(from, to + 1)
    }

    /** How many items the wheel has to go on, less than zero for back. Null: nobody can tell. */
    fun stepsTo(visible: List<String>, selectedIndex: Int, target: String, increasingForward: Boolean = true, knownModulus: Int? = null): Int? {
        val shown = visible.getOrNull(selectedIndex) ?: return null
        visible.indices.filter { matches(visible[it], target) }.minByOrNull { abs(it - selectedIndex) }?.let { return it - selectedIndex }
        val want = numericTarget(target) ?: return null
        val now = number(shown) ?: return null
        val steps = itemsBetween(now, want, knownModulus ?: modulus(visible), visible)
        return if (increasingForward) steps else -steps
    }

    internal fun itemsBetween(now: Int, want: Int, modulus: Int?, visible: List<String>): Int {
        val far = distance(now, want, modulus)
        val steps = far / stride(visible)
        return if (steps == 0 && far != 0) (if (far < 0) -1 else 1) else steps
    }

    /** The way in pixels, in pieces that fit on the wheel. */
    fun drags(steps: Int, itemHeight: Int, maxDrag: Int): List<Int> {
        if (steps == 0 || itemHeight <= 0) return emptyList()
        val each = maxOf(1, maxDrag / itemHeight)
        val sign = if (steps < 0) -1 else 1
        return (0 until abs(steps) step each).map { sign * minOf(each, abs(steps) - it) * itemHeight }
    }

    /** Short values, one above the other in the middle, at even distances. */
    fun looksLikeWheel(items: List<Item>, left: Int, right: Int): Boolean {
        val texts = items.map { normalize(it.text) }
        if (items.size !in 3..9 || texts.distinct().size != items.size || texts.any { it.length !in 1..8 }) return false
        val middle = (left + right) / 2.0
        if (items.any { abs(it.centerX - middle) > (right - left) * OFF_CENTRE }) return false
        val gaps = items.zipWithNext { a, b -> b.centerY - a.centerY }
        return gaps.min() > 0 && gaps.max() < gaps.min() * 1.5
    }

    /** The real height of an item, from how far a drag brought the wheel. */
    fun calibrated(dragged: Int, moved: Int): Int? = if (moved == 0) null else abs((dragged / moved.toDouble()).roundToInt()).takeIf { it > SAME_ROW }

    private const val MAX_DIGITS = 6
    private const val NEAR_START = 3
    private const val SAME_ROW = 2
    private const val REACH = 0.75
    private const val OFF_CENTRE = 0.15
    /** The last value is missing: 12 on a clock, or the last day of a month. */
    private val LAST_BUT_ONE = setOf(11, 27, 28, 29, 30)
    private val CLOCK_STRIDES = setOf(5, 10, 15, 20, 30)
    private val DIGITS = Regex("[0-9]+")
    private val NUMBER = Regex("(?<![^\\s(])-?[0-9]+|[0-9]+")
    private val PARTS = Regex("[,:;|/()\\[\\]<>，、：；（）【】]+")
}
