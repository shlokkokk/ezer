package com.shlok.ezer.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentsTest {
    @Test
    fun chineseSegmentsJoinWithoutSpace() {
        val s = Segments()
        assertEquals("\u5e2e\u6211", s.partial("\u5e2e\u6211"))
        s.segmentDone("\u5e2e\u6211\u8ba2\u7968")
        assertEquals("\u5e2e\u6211\u8ba2\u7968\u660e\u5929", s.partial("\u660e\u5929"))
    }

    @Test
    fun englishSegmentsJoinWithOneSpace() {
        val s = Segments()
        s.segmentDone("book a")
        assertEquals("book a train", s.partial("train"))
        s.segmentDone("train")
        assertEquals("book a train", s.full())
    }

    @Test
    fun fullTrimsAndIncludesPendingPartial() {
        val s = Segments()
        s.segmentDone("  hello ")
        s.partial(" world  ")
        assertEquals("hello world", s.full())
    }

    @Test
    fun blankSegmentsAreIgnored() {
        val s = Segments()
        s.segmentDone("\u4f60\u597d")
        s.segmentDone("")
        assertEquals("\u4f60\u597d", s.full())
    }

    @Test
    fun partialSplitsLastFourCodePointsAsTail() {
        assertEquals(SpeechEvent.Partial("\u5e2e\u6211\u8ba2", "\u660e\u5929\u4e0b\u5348"), Segments.split("\u5e2e\u6211\u8ba2\u660e\u5929\u4e0b\u5348"))
        assertEquals(SpeechEvent.Partial("", "hi"), Segments.split("hi"))
        assertEquals(SpeechEvent.Partial("a", "b😀cd"), Segments.split("ab😀cd"))
    }
}
