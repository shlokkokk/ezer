package com.shlok.ezer.core.engine.screen.sight

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/** A box a model drew around something, 0 to 999. [seen]: what it says stands in it. */
internal class MarkedBox(val left: Int, val top: Int, val right: Int, val bottom: Int, val seen: String?) {
    val x: Int get() = mid(left, right)
    val y: Int get() = mid(top, bottom)

    fun has(px: Int, py: Int) = px in left..right && py in top..bottom

    /** Each has the middle of the other. */
    fun agrees(e: UiElement) = has(e.midX, e.midY) && x in e.bounds[0]..e.bounds[2] && y in e.bounds[1]..e.bounds[3]

    fun agrees(o: MarkedBox) = has(o.x, o.y) && o.has(x, y)

    companion object {
        private const val MAX_SEEN = 120
        private const val NUMBER = "(\\d+(?:\\.\\d+)?)"
        private const val NUMBERS = "\\[\\s*$NUMBER\\s*,\\s*$NUMBER\\s*,\\s*$NUMBER\\s*,\\s*$NUMBER\\s*]"
        private val NAMED = Regex("\"?bbox_2d\"?\\s*:\\s*$NUMBERS")
        private val FOUR = Regex(NUMBERS)
        private val SEEN = Regex("\"seen\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

        /** The one box of [reply]. Null when there is none, more than one, or one that makes no sense on a scale of 0 to 1000. */
        fun read(reply: String): MarkedBox? {
            val text = reply.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            // Numbers in the text of the element are no box.
            val seen = SEEN.find(text)
            val rest = if (seen == null) text else text.removeRange(seen.range)
            if (FOUR.findAll(rest).count() != 1) return null
            val match = NAMED.find(rest) ?: FOUR.matchEntire(rest) ?: return null
            val v = match.groupValues.drop(1).map { it.toDouble() }
            val (l, t, r, b) = v
            // All of it below 1 is a share of the screen, which says nothing here.
            if (v.any { it > FULL } || r <= l || b <= t || v.all { it <= 1 }) return null
            fun scale(n: Double) = (n * 999 / FULL).roundToInt()
            return MarkedBox(scale(l), scale(t), scale(r), scale(b), seen?.groupValues?.get(1)?.let(::plain)?.trim()?.takeWhole(MAX_SEEN)?.ifEmpty { null })
        }

        private fun plain(quoted: String) = runCatching { (Json.parseToJsonElement("\"$quoted\"") as JsonPrimitive).content }.getOrDefault(quoted)

        private const val FULL = 1000
    }
}

internal val UiElement.midX: Int get() = mid(bounds[0], bounds[2])
internal val UiElement.midY: Int get() = mid(bounds[1], bounds[3])

private fun mid(a: Int, b: Int) = (a + b + 1) / 2
