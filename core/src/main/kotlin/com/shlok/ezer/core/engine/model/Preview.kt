package com.shlok.ezer.core.engine.model

/**
 * Collects the text of a reply and shows it to the caller while it grows. The caller always gets the whole text, so a long one is shown
 * only every [PAUSE_MS]. Otherwise the work would grow with the square of the length.
 */
internal class Preview(private val outside: Outside, private val show: ((String) -> Unit)?) {
    private val text = StringBuilder()
    private var shown = 0
    private var shownAt = 0L

    fun isEmpty() = text.isEmpty()

    fun add(piece: String) {
        text.append(piece)
        if (show == null || text.length == shown) return
        if (text.length <= SHORT || outside.elapsedMs() - shownAt >= PAUSE_MS) showNow()
    }

    /** The whole text. The caller has seen all of it afterwards. */
    fun end(): String {
        if (text.length > shown) showNow()
        return text.toString()
    }

    private fun showNow() {
        shown = text.length
        shownAt = outside.elapsedMs()
        show?.invoke(text.toString())
    }

    private companion object {
        const val SHORT = 4_000
        const val PAUSE_MS = 50L
    }
}
