package com.shlok.ezer.ui

import com.shlok.ezer.chat.ui.AttachmentMessage
import com.shlok.ezer.chat.ui.ChatCopy
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.i18n.ScreenCopy
import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class QuoteMessageTest {
    @get:Rule val texts = EnglishStrings()

    private val ezer = QuoteMessage.Quote(QuoteMessage.From.Ezer, "light rain tomorrow morning\nclearing in the afternoon")

    @Test fun quotesAndAttachmentsTogether() {
        val goal = ChatViewModel.withAttachments(QuoteMessage.compose(ezer, "edit it like this"), listOf("/workspace/inbox/a.pdf" to 2048L))
        val q = QuoteMessage.parse(goal)
        assertEquals(ezer, q.quote)
        val a = AttachmentMessage.parse(q.words)
        assertEquals("edit it like this", a.words)
        assertEquals(listOf("a.pdf"), a.files.map { it.name })
        val only = QuoteMessage.parse(ChatViewModel.withAttachments(QuoteMessage.compose(ezer, ""), listOf("/workspace/inbox/a.pdf" to 2048L)))
        assertEquals(ezer, only.quote)
        assertEquals("a.pdf", AttachmentMessage.plain(only.words))
    }

    @Test fun titlesSkipTheQuote() {
        val goal = QuoteMessage.compose(ezer, "do I need an umbrella then")
        assertEquals("do I need an umbrella then", ChatCopy.plainTitle(goal))
        assertEquals("do I need an umbrella then", ScreenCopy.plain(goal))
    }

    @Test fun answersCopyAsPlainText() {
        assertEquals(
            "Shanghai today is sunny, see weather\n\nkey point\n\n• in the morning 12 degrees\n• afternoon 20 degrees\n\n1. bring an umbrella\n2. wear a coat\n\n> watch for a cold snap\n\nval x = 1\n\ncity\tweather\nShanghai\tsunny",
            MarkdownModel.toPlainText(
                "Shanghai today is **sunny**, see [weather](https://example.com)\n\n## key point\n\n- in the morning 12 degrees\n- afternoon *20* degrees\n\n1. bring an umbrella\n2. wear a coat\n\n> watch for a cold snap\n\n" +
                    "```kotlin\nval x = 1\n```\n\n---\n\n| city | weather |\n| --- | --- |\n| Shanghai | sunny |",
            ),
        )
        assertEquals("", MarkdownModel.toPlainText(""))
    }
}
