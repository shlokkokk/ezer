package com.shlok.ezer.core.engine.agent

/**
 * Browser tab metadata block attached to a user turn.
 * Nested "[End of page]" markers are neutralized to "[End]".
 */
data class AttachedPage(
    val title: String,
    val url: String,
    val selection: String = "",
) {
    fun format(): String {
        val safeTitle = clean(title, MAX_TITLE)
        val safeUrl = clean(url, MAX_URL)
        val safeSelection = clean(selection, MAX_SELECTION)
        return buildString {
            append(HEADER)
            if (safeTitle.isNotEmpty()) append("\nTitle: ").append(safeTitle)
            if (safeUrl.isNotEmpty()) append("\nURL: ").append(safeUrl)
            if (safeSelection.isNotEmpty()) append("\nSelection:\n").append(safeSelection)
            append('\n').append(FOOTER)
        }
    }

    companion object {
        const val MAX_TITLE = 200
        const val MAX_SELECTION = 2000
        const val MAX_URL = 1000
        const val HEADER = "[Attached page]"
        const val FOOTER = "[End of page]"
        private const val NEUTRAL_FOOTER = "[End]"

        private val BLOCK_RE = Regex("\\[Attached page\\][\\s\\S]*?\\[End of page\\]", RegexOption.IGNORE_CASE)
        private val FOOTER_RE = Regex(Regex.escape(FOOTER), RegexOption.IGNORE_CASE)

        fun clean(text: String, maxChars: Int): String =
            FOOTER_RE.replace(text, NEUTRAL_FOOTER).trim().take(maxChars)

        fun strip(text: String): String =
            BLOCK_RE.replace(text, "").trim()
    }
}
