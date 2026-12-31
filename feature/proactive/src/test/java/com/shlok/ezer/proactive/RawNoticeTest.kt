package com.shlok.ezer.proactive

import android.app.Notification
import com.shlok.ezer.core.engine.proactive.NoticeMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawNoticeTest {
    private val raw = RawNotice("k", "com.tencent.mm", 42, "Zhang San", null, "one line", emptyList(), false, 0, false, true, null)

    @Test fun bigTextWinsOverText() {
        assertEquals("expanded long text", raw.copy(bigText = "expanded long text").toRecord().text)
        assertEquals("one line", raw.copy(bigText = "  ").toRecord().text)
        assertEquals("", raw.copy(text = null).toRecord().text)
        assertEquals("", raw.copy(title = null).toRecord().title)
    }

    @Test fun usesSystemPostTime() = assertEquals(42L, raw.toRecord().postedAtMs)

    @Test fun flagBitsBecomeTraits() {
        val r = raw.copy(flags = Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_ONGOING_EVENT,
            clearable = false, category = "call").toRecord()
        assertTrue(r.groupSummary)
        assertTrue(r.foregroundService)
        assertTrue(r.ongoing)
        assertFalse(r.clearable)
        assertEquals("call", r.category)
        val plain = raw.toRecord()
        assertFalse(plain.groupSummary || plain.foregroundService || plain.ongoing)
    }

    @Test fun conversationNameAndGroupOnlyComeFromMessagingStyle() {
        val styled = raw.copy(messagingStyle = true, title = "hiking group: Zhang San", conversationTitle = "hiking group", groupConversation = true).toRecord()
        assertEquals("hiking group", styled.conversationTitle)
        assertEquals(true, styled.group)
        val plain = raw.copy(conversationTitle = "hiking group", groupConversation = true).toRecord()
        assertEquals(null, plain.conversationTitle)
        assertEquals(null, plain.group)
    }

    @Test fun lowImportanceMeansSilent() {
        assertFalse(raw.toRecord().silent)
        assertTrue(raw.copy(importance = 2).toRecord().silent)
        assertTrue(raw.copy(importance = 1).toRecord().silent)
        assertFalse(raw.copy(importance = 3).toRecord().silent)
        assertFalse(raw.copy(importance = 4).toRecord().silent)
    }

    @Test fun conversationFromStyleOrMessages() {
        assertFalse(raw.toRecord().conversation)
        assertTrue(raw.copy(messagingStyle = true).toRecord().conversation)
        assertTrue(raw.copy(messages = listOf(NoticeMessage("a", "hi", 1))).toRecord().conversation)
    }
}
