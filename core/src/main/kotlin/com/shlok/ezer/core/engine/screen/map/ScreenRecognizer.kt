package com.shlok.ezer.core.engine.screen.map

/** [confidence]: 0 to 1. [matched]: the texts it was known by. */
data class Recognition(val id: String, val confidence: Double, val matched: Set<String>)

object ScreenRecognizer {
    /** Which of [nodes] shows [texts], or null when none is likely enough. Words that stand on many screens say little. */
    fun identify(texts: Set<String>, nodes: List<ScreenNode>, confidenceMin: Double = 0.5): Recognition? {
        val screens = nodes.flatMap { it.anchors.keys }.groupingBy { it }.eachCount()
        return nodes.mapNotNull { n ->
            val matched = n.anchors.keys.filterTo(LinkedHashSet()) { it in texts }
            if (matched.isEmpty()) return@mapNotNull null
            val rarity = matched.map { 1.0 / screens.getValue(it) }.average()
            Recognition(n.id, matched.size.toDouble() / n.anchors.size * rarity, matched)
        }.maxWithOrNull(compareBy({ it.confidence }, { it.matched.size }))?.takeIf { it.confidence >= confidenceMin }
    }
}
