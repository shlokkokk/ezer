package com.shlok.ezer.core.engine.screen.map

/** A map in words, for the model. */
object ScreenMapRender {
    fun renderPosition(graph: ScreenGraph, currentId: String?): String = graph.nodes[currentId]?.let { "You are on the \"${label(it)}\" screen" }.orEmpty()

    /** The map with the place that shows [texts], null when there is no map or the screen could not be read. */
    fun renderMapFor(graph: ScreenGraph?, texts: Set<String>?): String? =
        if (graph == null || texts == null || graph.nodes.isEmpty()) null else renderMap(graph, ScreenRecognizer.identify(texts, graph.nodes())?.id)

    fun renderMap(graph: ScreenGraph, currentId: String?, maxScreens: Int = 12, maxChars: Int = 1200): String {
        if (graph.nodes.isEmpty()) return ""
        val lines = mutableListOf("Screens (${graph.nodes.size}): " + graph.nodes().map(::label).sorted().take(maxScreens).joinToString(" / "))
        graph.nodes[currentId]?.let { here ->
            lines += "Currently on the \"${label(here)}\" screen"
            val ways = here.transitions.values.filter { it.to != here.id }.mapNotNull { t -> graph.nodes[t.to]?.let { "  ${step(t)} \u2192 ${label(it)}" } }
            if (ways.isNotEmpty()) lines += listOf("From this screen you can go:") + ways
        }
        return lines.joinToString("\n").take(maxChars)
    }

    private fun step(t: Transition): String = t.action.removePrefix("phone_").removePrefix("web_") + t.target?.let { " \"$it\"" }.orEmpty()

    private fun label(n: ScreenNode): String = n.anchors.keys.sorted().joinToString(", ").ifEmpty { n.id.take(8) }
}
