package com.shlok.ezer.channel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelGroupMentionsTest {
    
    private val pasted = "why the error\n```\n    def foo():\n        return 1\n```\n    at com.foo.Bar(Bar.java:12)\n        at com.foo.Baz(Baz.java:34)"

    @Test
    fun `code blocks and indented lines keep their spaces`() {
        assertEquals(pasted, ChannelGroupMentions.extractUserIdMention("<@123> $pasted", "123"))
        assertEquals(pasted, ChannelGroupMentions.extractTelegramGroupText("@Ezer_Bot $pasted", "ezer_bot", isReplyToBot = false))
    }

    @Test
    fun `extra spaces inside a plain line still collapse`() {
        assertEquals("check battery", ChannelGroupMentions.extractUserIdMention("<@!123>   check   battery", "123"))
        assertEquals("check battery", ChannelGroupMentions.extractTelegramGroupText("@Ezer_Bot   check   battery", "ezer_bot", isReplyToBot = false))
        assertEquals("", ChannelGroupMentions.extractUserIdMention("<@123>   ", "123"))
        assertEquals("```\n  a  b\n```\ncheck battery", ChannelGroupMentions.extractUserIdMention("<@123> ```\n  a  b\n```\ncheck   battery", "123"))
    }

    @Test
    fun `no mention means no message`() {
        assertNull(ChannelGroupMentions.extractUserIdMention("hello <@124>", "123"))
        assertNull(ChannelGroupMentions.extractUserIdMention("hello", null))
        assertNull(ChannelGroupMentions.extractTelegramGroupText("hello @ezer_bot2", "ezer_bot", isReplyToBot = false))
        assertEquals("hi there", ChannelGroupMentions.extractTelegramGroupText("hi there", "ezer_bot", isReplyToBot = true))
    }

    @Test
    fun `a mention with nothing after it is bare, anything carried makes it a request`() {
        val bare = ChannelGroupMentions.extractUserIdMention("<@123>  ", "123")!!
        assertTrue(ChannelGroupMentions.isBareMention(bare, hasAttachments = false, quotesMessage = false))
        assertTrue(ChannelGroupMentions.isBareMention(
            ChannelGroupMentions.extractTelegramGroupText("@ezer_bot", "ezer_bot", isReplyToBot = false)!!,
            hasAttachments = false, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention("check battery", hasAttachments = false, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention(bare, hasAttachments = true, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention(bare, hasAttachments = false, quotesMessage = true))
    }
}
