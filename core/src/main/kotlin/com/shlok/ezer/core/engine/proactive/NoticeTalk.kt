package com.shlok.ezer.core.engine.proactive

/** Writes the chat message in which Ezer tells about new notifications. The texts around them come from the app. */
object NoticeTalk {
    const val ITEMS_MAX = 6
    const val APP_MAX = 40
    const val TITLE_MAX = 60
    const val TEXT_MAX = 200
    const val REASON_MAX = 80

    data class Item(val app: String, val time: String, val title: String, val text: String, val reason: String)

    class Copy(val intro: (Int) -> String, val reason: (String) -> String, val more: (Int) -> String, val outro: String)

    /** [shown]: how many of the notifications are in the text. */
    class Composed(val text: String, val shown: Int)

    fun compose(items: List<Item>, copy: Copy): Composed? {
        if (items.isEmpty()) return null
        val shown = items.take(ITEMS_MAX)
        val parts = buildList {
            add(copy.intro(shown.size))
            shown.forEachIndexed { i, item -> add(paragraph(i + 1, item, copy)) }
            if (items.size > shown.size) add(copy.more(items.size - shown.size))
            add(copy.outro)
        }
        return Composed(parts.joinToString("\n\n"), shown.size)
    }

    private fun paragraph(number: Int, item: Item, copy: Copy): String {
        val head = listOf(field(item.app, APP_MAX), field(item.title, TITLE_MAX), field(item.time, APP_MAX))
        val text = field(item.text, TEXT_MAX)
        val reason = field(item.reason, REASON_MAX)
        return listOfNotNull(
            "**$number. ${head.first()}${head.drop(1).filter(String::isNotEmpty).joinToString("") { " · $it" }}**",
            text.takeIf(String::isNotEmpty)?.let { "“$it”" },
            reason.takeIf(String::isNotEmpty)?.let(copy.reason),
        ).joinToString("\n")
    }

    private fun field(s: String, max: Int): String = plain(NoticeFilter.clean(s, max))

    private const val MARKDOWN = "\\`*_[]<>&~#|"

    /** The chat shows Markdown. In someone else's words those signs are only signs, or a notification could put a link in Ezer's mouth. */
    fun plain(s: String): String = s.asIterable().joinToString("") { if (it in MARKDOWN) "\\$it" else it.toString() }
}
