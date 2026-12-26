package com.shlok.ezer.core.engine.proactive

object NoticeTalk {
    const val ITEMS_MAX = 6
    const val APP_MAX = 40
    const val TITLE_MAX = 60
    const val TEXT_MAX = 200
    const val REASON_MAX = 80

    data class Item(
        val app: String,
        val time: String,
        val title: String,
        val text: String,
        val reason: String,
    )

    class Copy(
        val intro: (Int) -> String,
        val reason: (String) -> String,
        val more: (Int) -> String,
        val outro: String,
    )

    class Composed(val text: String, val shown: Int)

    private val ESCAPE_CHARS = setOf('\\', '`', '*', '_', '[', ']', '<', '>', '&', '~', '#', '|')

    fun compose(items: List<Item>, copy: Copy): Composed {
        if (items.isEmpty()) return Composed("", 0)
        val shownItems = items.take(ITEMS_MAX)
        val sb = StringBuilder()
        sb.append(copy.intro(items.size))
        for (item in shownItems) {
            val app = plain(NoticeFilter.clean(item.app, APP_MAX))
            val time = plain(item.time)
            val title = plain(NoticeFilter.clean(item.title, TITLE_MAX))
            val text = plain(NoticeFilter.clean(item.text, TEXT_MAX))
            val reason = plain(NoticeFilter.clean(item.reason, REASON_MAX))

            sb.append("\n- **").append(app).append("**")
            if (time.isNotEmpty()) sb.append(" (").append(time).append(")")
            if (title.isNotEmpty()) sb.append(" ").append(title)
            if (text.isNotEmpty()) sb.append(": ").append(text)
            if (reason.isNotEmpty()) sb.append(" ").append(copy.reason(reason))
        }
        val remaining = items.size - shownItems.size
        if (remaining > 0) {
            sb.append("\n").append(copy.more(remaining))
        }
        if (copy.outro.isNotEmpty()) {
            sb.append("\n").append(copy.outro)
        }
        return Composed(sb.toString(), shownItems.size)
    }

    fun plain(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            if (c in ESCAPE_CHARS) sb.append('\\')
            sb.append(c)
        }
        return sb.toString()
    }
}
