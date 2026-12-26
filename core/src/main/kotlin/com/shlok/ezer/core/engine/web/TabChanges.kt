package com.shlok.ezer.core.engine.web

data class TabInfo(val tabId: String, val url: String, val title: String, val current: Boolean)

/** Tells the model about tabs that came or went because of a step. */
object TabChanges {
    private const val URL_CHARS = 120

    /** Null when nothing changed. [reason] says why a tab was closed, when that is known. */
    fun describe(before: List<TabInfo>, after: List<TabInfo>, actedOn: String?, reason: (String) -> String?): String? {
        val opened = after.filter { a -> before.none { it.tabId == a.tabId } }
        val closed = before.filter { b -> after.none { it.tabId == b.tabId } }
        if (opened.isEmpty() && closed.isEmpty()) return null
        val current = after.firstOrNull { it.current }
        val lines = opened.map { tab ->
            val url = tab.url.takeUnless { it.isBlank() || it == "about:blank" }?.let { " (${it.take(URL_CHARS)})" }.orEmpty()
            "This opened a new tab ${tab.tabId}$url" + if (tab.current) " and it is now the current tab: the web_ tools act on it." else "."
        } + closed.map { tab ->
            "Tab ${tab.tabId}${if (tab.tabId == actedOn) " (the page you acted on)" else ""} was closed${WHY[reason(tab.tabId)].orEmpty()}."
        } + listOfNotNull(when {
            current == null || current.tabId == actedOn -> null
            after.any { it.tabId == actedOn } -> "The page you acted on stays open as tab $actedOn; switch back with web_tabs when you need it."
            current !in opened -> "The current tab is now ${current.tabId}."
            else -> null
        })
        return lines.joinToString(" ")
    }

    private val WHY = mapOf("limit" to " to stay within the tab limit", "page_closed" to " by the page itself", "crashed" to " because it crashed")
}
