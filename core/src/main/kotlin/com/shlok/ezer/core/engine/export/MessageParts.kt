package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage

/** A stored message taken apart: what the user wrote, and what the app put around it. */
internal class MessageParts(
    val page: AttachedPage.Page?,
    val quote: QuoteMessage.Quote?,
    val screens: List<String>,
    val files: List<String>,
    val words: String,
) {
    companion object {
        /** The order is fixed: page and quote are only known at the start, the page is the outer one. */
        fun of(stored: String): MessageParts {
            val page = AttachedPage.parse(PageValues.plain(stored))
            val quote = QuoteMessage.parse(page.words)
            val screens = UserScreenMessage.parse(quote.words)
            val files = AttachmentLines.parse(screens.words)
            return MessageParts(page.page, quote.quote, screens.screens, files.files.map { it.first }, files.words)
        }
    }
}
