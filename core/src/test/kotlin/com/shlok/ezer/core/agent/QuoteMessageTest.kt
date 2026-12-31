package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuoteMessageTest {
    private val ezer = QuoteMessage.Quote(QuoteMessage.From.Ezer, "Light rain tomorrow morning\nClearing in the afternoon")

    @Test fun theModelSeesWhoIsQuotedAndWhat() {
        assertEquals(
            "> [Quoting your earlier reply]\n> Light rain tomorrow morning\n> Clearing in the afternoon\n\nShould I bring an umbrella",
            QuoteMessage.compose(ezer, "Should I bring an umbrella"),
        )
        assertEquals(
            "> [Quoting my earlier message]\n> Check tomorrow's weather for me\n\nMake it the day after",
            QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "Check tomorrow's weather for me"), "Make it the day after"),
        )
        assertEquals(
            "> [Quoting your earlier reply]\n> First paragraph\n>\n> Second paragraph\n\nContinue",
            QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, "First paragraph\n\nSecond paragraph"), "Continue"),
        )
    }

    @Test fun noQuoteLeavesTheWordsAlone() {
        assertEquals("Check the weather", QuoteMessage.compose(null, "Check the weather"))
        assertEquals("Check the weather", QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, "  "), "Check the weather"))
    }

    @Test fun longQuotesAreClipped() {
        val long = "w".repeat(QuoteMessage.MAX_CHARS + 50)
        val clipped = QuoteMessage.clip(long)
        assertEquals(QuoteMessage.MAX_CHARS + 1, clipped.length)
        assertTrue(clipped.endsWith("…"))
        assertEquals("Short", QuoteMessage.clip("  Short \n"))
        val sent = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, long), "This passage is too long")
        assertEquals(clipped, QuoteMessage.parse(sent).quote?.text)
    }

    
    @Test fun aQuoteIsNotCutInsideAnEmoji() {
        val long = "w".repeat(QuoteMessage.MAX_CHARS - 1) + "🎉more after"
        assertEquals("w".repeat(QuoteMessage.MAX_CHARS - 1) + "…", QuoteMessage.clip(long))
        val fits = "w".repeat(QuoteMessage.MAX_CHARS - 2) + "🎉"
        assertEquals(fits, QuoteMessage.clip(fits))
    }

    @Test fun parsesBackWhatWasComposed() {
        val p = QuoteMessage.parse(QuoteMessage.compose(ezer, "Should I bring an umbrella"))
        assertEquals(ezer, p.quote)
        assertEquals("Should I bring an umbrella", p.words)
        val blank = QuoteMessage.parse(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "a\n\nb"), "c"))
        assertEquals("a\n\nb", blank.quote?.text)
        assertEquals("c", blank.words)
    }

    @Test fun oldMessagesHaveNoQuote() {
        assertNull(QuoteMessage.parse("Check the weather").quote)
        assertEquals("Check the weather", QuoteMessage.parse("Check the weather").words)
        assertNull(QuoteMessage.parse("> I wrote this line myself\nafter").quote)
        assertEquals("> I wrote this line myself\nafter", QuoteMessage.words("> I wrote this line myself\nafter"))
    }

    @Test fun storedTurnsKeepTheQuote() {
        val goal = QuoteMessage.compose(ezer, "Should I bring an umbrella")
        val context = (Conversation.context(listOf(Turn(goal, "Bring", "succeeded")))!!.parts.single() as Part.Text).text
        assertTrue(context.contains("[Quoting your earlier reply]"))
        assertTrue(context.contains("Light rain tomorrow morning"))
    }
}
