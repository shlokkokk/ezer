package com.shlok.ezer.core.engine.model

/** Names that a model thinks up, for chats and tasks. One that is too long is refused, never cut. */
object ModelName {
    val Title = Limit(16, 40)
    val Task = Limit(24, 60)

    data class Limit(val cjk: Int, val alphabetic: Int) {
        fun of(name: String): Int = if (name.codePoints().anyMatch(::isEastAsian)) cjk else alphabetic
    }

    fun accept(raw: String?, limit: Limit): String? {
        val line = raw?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: return null
        val name = line.replace(START, "").replace(LINK, "$1").replace("**", "").replace("`", "").bare().trimEnd { it.isWhitespace() || it in ENDINGS }.bare()
        return name.takeIf { it.isNotEmpty() && it.length <= limit.of(it) }
    }

    private fun String.bare() = trim { it.isWhitespace() || it in WRAPPING }
    private const val WRAPPING = "\"'`*#\u201C\u201D\u2018\u2019"
    private const val ENDINGS = ".,;:!?"
    /** Formatting inside a name would show as signs, the name is never drawn as markdown. */
    private val LINK = Regex("\\[([^\\]]+)\\]\\([^)]*\\)")
    private val START = Regex("^(?:title|name)\\s*:\\s*", RegexOption.IGNORE_CASE)
}
