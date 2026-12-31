package com.shlok.ezer.core.screen.observation

import com.shlok.ezer.core.engine.model.takeWhole

object Untrusted {
    const val OPEN = "<untrusted>"
    const val CLOSE = "</untrusted>"
    const val OVERHEAD = 2 + OPEN.length + CLOSE.length

    
    fun wrap(text: String): String = if (text.isEmpty()) text else "$OPEN\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    
    fun wrap(text: String, source: String): String =
        if (text.isEmpty()) text else "<untrusted source=\"${source.replace("\"", "&quot;")}\">\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    
    fun wrapWithin(text: String, maxChars: Int): String {
        require(maxChars >= OVERHEAD)
        val escaped = text.replace(CLOSE, "<\\/untrusted>")
        return if (escaped.isEmpty()) escaped else "$OPEN\n${escaped.takeWhole(maxChars - OVERHEAD)}\n$CLOSE"
    }
}
