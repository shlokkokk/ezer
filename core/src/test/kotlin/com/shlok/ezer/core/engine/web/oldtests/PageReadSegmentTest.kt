package com.shlok.ezer.core.engine.web.oldtests

import com.shlok.ezer.core.engine.web.*
import com.shlok.ezer.core.engine.web.cdp.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageReadSegmentTest {
    private val emoji = "🎉"

    @Test fun aCutInsideAnEmojiLeavesTheWholeEmojiToTheNextSegment() {
        val page = "Pr $emoji al"
        val first = PageRead(maxChars = 4, offset = 0).segment(page)
        assertEquals("Pr ", first.text)
        assertTrue(first.truncated)
        assertEquals(3, first.nextOffset)
        val next = PageRead(maxChars = 4, offset = 3).segment(page)
        assertEquals("$emoji a", next.text)
        assertEquals(7, next.nextOffset)
        val last = PageRead(maxChars = 4, offset = 7).segment(page)
        assertEquals("l", last.text)
        assertFalse(last.truncated)
        assertNull(last.nextOffset)
    }

    @Test fun aCutOutsideAnEmojiIsWhereItAlwaysWas() {
        val page = "Pr $emoji al"
        val (text, next) = PageRead(maxChars = 5, offset = 0).segment(page)
        assertEquals("Pr $emoji", text)
        assertEquals(5, next)
        val whole = PageRead(maxChars = 8, offset = 0).segment(page)
        assertEquals(page, whole.text)
        assertNull(whole.nextOffset)
        val tiny = PageRead(maxChars = 1, offset = 1).segment(page)
        assertEquals("r", tiny.text)
        assertEquals(2, tiny.nextOffset)
    }

    
    @Test fun aOneUnitSegmentDoesNotGetStuckOnAnEmoji() {
        val seg = PageRead(maxChars = 1, offset = 3).segment("Pr $emoji al")
        assertEquals(1, seg.text.length)
        assertEquals(4, seg.nextOffset)
    }

    @Test fun anOffsetPastTheEndGivesAnEmptyLastSegment() {
        val seg = PageRead(maxChars = 100, offset = 50).segment("Pr $emoji al")
        assertEquals("", seg.text)
        assertFalse(seg.truncated)
        assertNull(seg.nextOffset)
    }

    @Test fun pagingThroughAnEmojiRichTextLosesNothingAndNeverSplitsACharacter() {
        val text = "Seg 😀 md $emoji$emoji nd 👍🏿 x.".repeat(3) + "🙂"
        for (max in 2..9) {
            val segments = mutableListOf<String>()
            var next: Int? = 0
            var reads = 0
            while (next != null) {
                val seg = PageRead(max, next).segment(text)
                segments += seg.text
                assertTrue("max=$max this segment exceeds the limit", seg.text.length <= max)
                assertEquals("max=$max finished reading but still reports a next segment", seg.nextOffset != null, seg.truncated)
                next = seg.nextOffset
                assertTrue("max=$max never finishes reading", ++reads <= text.length)
            }
            segments.forEach { s ->
                assertFalse("max=$max segment ends with half a high surrogate", s.isNotEmpty() && s.last().isHighSurrogate())
                assertFalse("max=$max segment starts with half a low surrogate", s.isNotEmpty() && s.first().isLowSurrogate())
            }
            assertEquals("max=$max", text, segments.joinToString(""))
        }
    }
}
