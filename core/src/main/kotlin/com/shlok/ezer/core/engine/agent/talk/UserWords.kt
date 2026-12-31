package com.shlok.ezer.core.engine.agent.talk

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.engine.tool.ToolDispatcher

/** What the user themselves said in a message, without what the app wrote around it. Only this counts as their will. */
object UserWords {
    /** What they typed. */
    fun typed(text: String, tools: ToolDispatcher): String = typed(tools.userWords(text))

    /** What they typed, and an earlier message of their own that they quoted. */
    fun said(text: String, tools: ToolDispatcher): String = said(tools.userWords(text))

    fun saidToDesk(text: String): String = said(AttachedPage.words(UserScreenMessage.parse(text).words))

    private fun typed(text: String): String = AttachmentLines.words(QuoteMessage.words(PageValues.ownWords(text)))

    private fun said(text: String): String {
        val quote = QuoteMessage.parse(PageValues.ownWords(text)).quote
        val own = if (quote?.from == QuoteMessage.From.You) quote.text else ""
        return sequenceOf(own, typed(text)).filter(String::isNotBlank).joinToString("\n")
    }
}
