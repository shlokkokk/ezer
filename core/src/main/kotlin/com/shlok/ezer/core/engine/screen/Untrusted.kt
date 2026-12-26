package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.engine.model.takeWhole

/** Marks text that came from a screen or a page, so that the model does not take it for an order. */
object Untrusted {
    const val OPEN: String = "<untrusted>"
    const val CLOSE: String = "</untrusted>"
    /** What the marks and line breaks add. */
    const val OVERHEAD: Int = OPEN.length + CLOSE.length + 2

    fun wrap(text: String): String = if (text.isEmpty()) "" else "$OPEN\n${inside(text)}\n$CLOSE"

    fun wrap(text: String, source: String): String = if (text.isEmpty()) "" else "<untrusted source=\"${source.replace("\"", "&quot;")}\">\n${inside(text)}\n$CLOSE"

    /** Not longer than [max] with its marks. */
    fun wrapWithin(text: String, max: Int): String {
        require(max >= OVERHEAD)
        return if (text.isEmpty()) "" else "$OPEN\n${inside(text).takeWhole(max - OVERHEAD)}\n$CLOSE"
    }

    /** Text cannot end its own marking. */
    private fun inside(text: String) = text.replace(CLOSE, "<\\/untrusted>")
}
