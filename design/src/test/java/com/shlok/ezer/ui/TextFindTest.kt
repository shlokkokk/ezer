package com.shlok.ezer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TextFindTest {
    @Test fun findsEveryOccurrenceIgnoringCase() {
        assertEquals(listOf(0..2, 4..6, 8..10), findRanges("Foo foo FOO", "foo"))
        assertEquals(listOf(1..2), findRanges("\u5728\u6587\u4ef6\u91cc\u67e5\u627e", "\u6587\u4ef6"))
    }

    @Test fun adjacentOccurrencesStaySeparate() {
        assertEquals(listOf(0..1, 2..3), findRanges("aaaa", "aa"))
    }

    @Test fun stopsAtTheLimit() {
        assertEquals(listOf(0..0, 1..1, 2..2), findRanges("aaaa", "a", limit = 3))
        assertEquals(emptyList<IntRange>(), findRanges("aaaa", "a", limit = 0))
    }

    @Test fun emptyQueryFindsNothing() {
        assertEquals(emptyList<IntRange>(), findRanges("abc", ""))
        assertEquals(emptyList<IntRange>(), findRanges("", "a"))
    }
}
