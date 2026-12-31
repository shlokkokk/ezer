package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.tool.ToolDispatcher

object UserWords {
    
    fun typed(text: String, tools: ToolDispatcher): String = typed(tools.userWords(text))

    
    fun said(text: String, tools: ToolDispatcher): String = said(tools.userWords(text))

    
    fun saidToDesk(text: String): String = said(AttachedPage.words(UserScreenMessage.parse(text).words))

    
    private fun typed(text: String): String = AttachmentLines.words(QuoteMessage.words(PageValues.ownWords(text)))

    private fun said(text: String): String {
        val words = PageValues.ownWords(text)
        val own = QuoteMessage.parse(words).quote?.takeIf { it.from == QuoteMessage.From.You }?.text
        return listOfNotNull(own, typed(words)).filter { it.isNotBlank() }.joinToString("\n")
    }
}
