package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.learn.replay.Route

/** The places `{1}`, `{2}` in a route, which stand for words that are different each time. */
internal object Slots {
    /** At most nine digits, so that a number is one. */
    private val SLOT = Regex("\\{([0-9]{1,9})\\}")
    private const val LONGEST = 8_000
    private const val MOST = 8

    /** So many places to cut are tried. A text that leaves more open is not clear enough. */
    private const val TRIES = 128

    fun mark(number: Int) = "{$number}"
    fun isIn(text: String) = SLOT.containsMatchIn(text)
    fun blanked(text: String, by: String) = SLOT.replace(text, by)

    /** Null when [text] has a place there is no value for. */
    fun fill(text: String, values: List<String>): String? {
        if (SLOT.findAll(text).any { it.number > values.size || it.number == 0 }) return null
        return SLOT.replace(text) { values[it.number - 1] }
    }

    private val MatchResult.number get() = groupValues[1].toInt()

    /** Whether [values] in their places make exactly [said]. Spaces do not count. A value that stands there twice could be meant either way. */
    fun fits(route: Route, values: List<String>, said: String): Boolean {
        val goal = PageValues.plain(said)
        return values.size == route.slots && values.all { isClear(it, goal) } && fill(PageValues.plain(route.template), values)?.squashed() == goal.squashed()
    }

    private fun isClear(value: String, goal: String) = value.isNotBlank() && occurrences(goal, value) == 1

    /** Reads the values out of what was [said]. Null when it does not fit the route, or fits in more than one way. */
    fun read(route: Route, said: String): List<String>? {
        val goal = PageValues.plain(said)
        val template = PageValues.plain(route.template)
        if (goal.length > LONGEST || template.length > LONGEST || route.slots !in 0..MOST) return null
        val order = SLOT.findAll(template).map { it.number }.toList()
        if (order.sorted() != (1..route.slots).toList()) return null
        if (order.isEmpty()) return emptyList<String>().takeIf { goal.squashed() == template.squashed() }
        val words = SLOT.split(template)
        // With nothing but a space in between, nobody can tell where one ends.
        if (!goal.startsWith(words.first()) || words.subList(1, words.lastIndex).any { it.isBlank() }) return null
        return Cuts(goal, words).only()?.let { found -> List(route.slots) { found[order.indexOf(it + 1)] } }?.takeIf { fits(route, it, goal) }
    }

    /** All ways to cut [goal] so that [words] stand between the values. */
    private class Cuts(private val goal: String, private val words: List<String>) {
        private val found = LinkedHashSet<List<String>>()
        private var tries = 0

        fun only(): List<String>? {
            cut(emptyList(), words.first().length)
            return found.singleOrNull()?.takeIf { tries <= TRIES }
        }

        private fun cut(values: List<String>, from: Int) {
            if (found.size > 1 || ++tries > TRIES) return
            if (values.size == words.size - 1) {
                if (from == goal.length) found += values
                return
            }
            val next = words[values.size + 1]
            fun take(end: Int) {
                val value = goal.substring(from, end)
                if (isClear(value, goal)) cut(values + value, end + next.length)
            }
            if (next.isEmpty()) {
                if (from < goal.length) take(goal.length)
                return
            }
            var end = goal.indexOf(next, from + 1)
            while (end >= 0 && found.size < 2 && tries <= TRIES) {
                take(end)
                end = goal.indexOf(next, end + 1)
            }
        }
    }

    private fun String.squashed() = filterNot(Char::isWhitespace)

    /** Also those that overlap. */
    fun occurrences(text: String, part: String): Int = generateSequence(text.indexOf(part)) { text.indexOf(part, it + 1) }.takeWhile { it >= 0 }.count()
}
