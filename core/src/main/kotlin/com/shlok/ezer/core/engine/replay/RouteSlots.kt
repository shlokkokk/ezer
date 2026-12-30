package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.miniapp.PageValues

internal object RouteSlots {
    private val SLOT = Regex("\\{(\\d+)\\}")
    private const val MAX_CHARS = 8_000
    private const val MAX_SLOTS = 8
    private const val MAX_SEARCH = 128

    fun extract(route: Route, said: String): List<String>? {
        val goal = PageValues.plain(said)
        val template = PageValues.plain(route.template)
        if (goal.length > MAX_CHARS || template.length > MAX_CHARS) return null
        if (route.slots !in 0..MAX_SLOTS) return null

        val matches = SLOT.findAll(template).toList()
        val ids = matches.mapNotNull { it.groupValues[1].toIntOrNull() }
        if (ids.size != route.slots) return null
        if (ids.sorted() != (1..route.slots).toList()) return null

        val parts = mutableListOf<String>()
        var cursor = 0
        for (m in matches) {
            parts += template.substring(cursor, m.range.first)
            cursor = m.range.last + 1
        }
        parts += template.substring(cursor)

        if (route.slots == 0) {
            return if (goal.filterNot(Char::isWhitespace) == parts.single().filterNot(Char::isWhitespace)) {
                emptyList()
            } else {
                null
            }
        }

        if (parts.drop(1).dropLast(1).any(String::isBlank)) return null
        val prefix = parts.first()
        if (!goal.startsWith(prefix)) return null

        val captured = arrayOfNulls<String>(route.slots)
        var found: List<String>? = null
        var count = 0
        var visits = 0
        var exhausted = false

        fun search(slotIdx: Int, pos: Int) {
            if (exhausted || count > 1) return
            if (++visits > MAX_SEARCH) {
                exhausted = true
                return
            }
            val nextLiteral = parts[slotIdx + 1]
            val slotId = ids[slotIdx]
            if (slotIdx == route.slots - 1) {
                if (!goal.endsWith(nextLiteral)) return
                val end = goal.length - nextLiteral.length
                if (end <= pos) return
                captured[slotId - 1] = goal.substring(pos, end)
                val list = captured.map { it ?: return }
                if (RouteMatcher.validated(route, list, said) != null) {
                    count++
                    found = list
                }
                return
            }
            var end = goal.indexOf(nextLiteral, pos + 1)
            while (end >= 0) {
                captured[slotId - 1] = goal.substring(pos, end)
                search(slotIdx + 1, end + nextLiteral.length)
                if (exhausted || count > 1) return
                end = goal.indexOf(nextLiteral, end + 1)
            }
        }

        search(0, prefix.length)
        return if (!exhausted && count == 1) found else null
    }
}
