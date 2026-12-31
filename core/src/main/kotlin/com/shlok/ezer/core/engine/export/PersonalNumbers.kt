package com.shlok.ezer.core.engine.export

/**
 * Phone, card and Aadhaar numbers. The digits are read as groups with what stands between them, then the shape of the groups decides.
 * Digits of every script count, and spaces and hyphens in all their Unicode forms.
 */
internal object PersonalNumbers {
    private class Group(val start: Int, val end: Int, val digits: String, val gap: String) {
        val size get() = digits.length
        /** One space or hyphen before this group. */
        val joined get() = gap == " " || gap == "-"
    }

    fun find(text: String): List<IntRange> {
        val found = mutableListOf<IntRange>()
        val run = mutableListOf<Group>()
        var i = 0
        while (i < text.length) {
            if (!Character.isDigit(text[i])) {
                i++
                continue
            }
            val start = i
            while (i < text.length && Character.isDigit(text[i])) i++
            val digits = buildString(i - start) { for (at in start until i) append(Character.digit(text[at], 10)) }
            val gap = if (run.isEmpty()) null else gap(text, run.last().end, start)
            if (gap == null) flush(text, run, found)
            run += Group(start, i, digits, gap.orEmpty())
        }
        flush(text, run, found)
        return found
    }

    private fun gap(text: String, from: Int, to: Int): String? {
        return buildString {
            for (i in from until to) {
                append(
                    when (val ch = text[i]) {
                        ' ', '\u00a0', '\u2007', '\u2009', '\u202f' -> ' '
                        '-', in '\u2010'..'\u2015', '\u2212' -> '-'
                        '.', '(', ')' -> ch
                        else -> return null
                    },
                )
            }
        }
    }

    private fun flush(text: String, run: MutableList<Group>, found: MutableList<IntRange>) {
        var i = 0
        while (i < run.size) {
            val open = opening(text, run[i].start)
            val count = if (open.plus) international(run, i) else national(run, i, open.start < run[i].start)
            if (count > 0) found += open.start until run[i + count - 1].end
            i += maxOf(count, 1)
        }
        run.clear()
    }

    private class Opening(val start: Int, val plus: Boolean)

    /** Looks for `+` and `(` right before the first digit. */
    private fun opening(text: String, digit: Int): Opening {
        val paren = digit > 0 && text[digit - 1] == '('
        val before = if (paren) digit - 2 else digit - 1
        val sign = text.getOrNull(before)
        if (sign == '+' || sign == '\uff0b') return Opening(before, true)
        return Opening(if (paren) digit - 1 else digit, false)
    }

    private fun international(run: List<Group>, from: Int): Int {
        // `+91 98765 43210 3.14`: a dot belongs to the number only between longer groups or if the number is written with dots.
        val dotted = run.getOrNull(from + 1)?.gap == "."
        var end = from + 1
        while (end < run.size && ('.' !in run[end].gap || dotted || run[end].size >= 3)) end++
        return if (run[end - 1].end - run[from].start >= 8) end - from else 0
    }

    /** How many groups from [from] on make up one number, 0 if none do. */
    private fun national(run: List<Group>, from: Int, paren: Boolean): Int {
        val left = run.size - from
        val first = run[from]
        val sizes = (0 until minOf(left, 5)).map { run[from + it].size }
        fun shape(vararg wanted: Int) = sizes.size >= wanted.size && wanted.indices.all { sizes[it] == wanted[it] }
        fun joined(count: Int) = (1 until count).all { run[from + it].joined }
        fun sameGap(count: Int) = joined(count) && (2 until count).all { run[from + it].gap == run[from + 1].gap }
        // Two whole numbers with a dot between them are no decimal number.
        fun decimal(count: Int) = first.gap == "." && run[from - 1].size < 10 || run.getOrNull(from + count)?.let { it.gap == "." && it.size < 10 } == true

        val us = if (first.digits == "1" && left > 3 && '(' !in run[from + 1].gap) 1 else 0
        if (left >= us + 3 && run[from + us].size == 3 && run[from + us + 1].size == 3 && run[from + us + 2].size == 4) {
            val gap = run[from + us + 1].gap
            val last = run[from + us + 2].gap
            val plain = gap.length == 1 && gap in " -." && last.length == 1 && last in " -."
            val bracket = (paren || us == 1) && gap in setOf(")", ") ", ")-") && last.length == 1 && last in " -."
            if ((plain || bracket) && first.gap != ".") return us + 3
        }
        if (shape(4, 4, 4, 4) && joined(4) && !decimal(4)) return 4
        if (shape(4, 6, 5) && joined(3) && !decimal(3) && first.digits[0] == '3') return 3
        if (shape(4, 4, 4) && sameGap(3) && first.gap != "." && first.digits[0] in '2'..'9' && run.getOrNull(from + 3)?.joined != true) return 3
        if (shape(3, 4, 4) && joined(3) && !decimal(3) && first.digits[0] == '1' && first.digits[1] in '3'..'9') return 3
        if (shape(2, 2, 2, 2, 2) && sameGap(5) && !decimal(5) && first.digits[0] == '0' && first.digits[1] != '0') return 5
        if (first.size == 11 && first.digits[0] == '1' && first.digits[1] in '3'..'9') return 1
        // The longest reading wins: 91 98765 43210 before 98765 43210.
        for (count in minOf(left, 3) downTo 1) {
            if (joined(count) && !decimal(count) && mobile(run, from, count)) return count
        }
        if (first.digits[0] == '0' && first.size in 3..5) {
            for (count in minOf(left, 3) downTo 2) {
                val others = sizes.subList(1, count)
                if (joined(count) && !decimal(count) && others.all { it >= 3 } && first.size + others.sum() in 10..11) return count
            }
        }
        return if (!decimal(1) && (card(first.digits) || (first.size == 11 && first.digits[0] == '0' && first.digits[1] != '0'))) 1 else 0
    }

    /** Indian mobile numbers. */
    private fun mobile(run: List<Group>, from: Int, count: Int): Boolean {
        val digits = (0 until count).joinToString("") { run[from + it].digits }
        val local = digits.takeLast(10)
        val prefix = digits.dropLast(10)
        if (local.length < 10 || local[0] !in '6'..'9' || prefix !in PREFIXES) return false
        // Gaps are only allowed after the prefix and in the middle.
        var at = 0
        return (0 until count - 1).all { i ->
            at += run[from + i].size
            at == prefix.length || at == prefix.length + 5
        }
    }

    private fun card(digits: String): Boolean {
        val known = (digits.length == 16 && digits[0] in '2'..'6') || (digits.length == 15 && (digits.startsWith("34") || digits.startsWith("37")))
        return known && digits.reversed().mapIndexed { i, ch ->
            val value = ch - '0'
            if (i % 2 == 0) value else (value * 2).let { if (it > 9) it - 9 else it }
        }.sum() % 10 == 0
    }

    private val PREFIXES = setOf("", "0", "91")
}
