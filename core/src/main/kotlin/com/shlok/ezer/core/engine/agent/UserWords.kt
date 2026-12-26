package com.shlok.ezer.core.engine.agent

/**
 * Extracts the user's plain words by stripping attached pages, attachment lines,
 * quoted messages, page value wrappers, and screen markers.
 */
object UserWords {
    private val SCREEN_MARKER_RE = Regex("\\[User screen[^\\]]*\\]", RegexOption.IGNORE_CASE)
    private val PAGE_VALUE_RE = Regex("<page_value>[\\s\\S]*?</page_value>", RegexOption.IGNORE_CASE)

    fun clean(raw: String): String {
        var text = raw
        text = PAGE_VALUE_RE.replace(text, "")
        text = AttachedPage.strip(text)
        text = QuoteMessage.strip(text)
        text = AttachmentLines.words(text)
        text = SCREEN_MARKER_RE.replace(text, "")
        return text.trim()
    }

    fun typed(raw: String): String = clean(raw)
    fun said(raw: String): String = clean(raw)
    fun saidToDesk(raw: String): String = clean(raw)
}
