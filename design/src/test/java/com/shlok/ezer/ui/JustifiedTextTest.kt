package com.shlok.ezer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class JustifiedTextTest {
    private fun ranges(text: String) = cjkGapRanges(text, 0, text.length)

    @Test
    fun gapsBetweenHanCharacters() {
        assertEquals(listOf(0..0, 1..1, 2..2), ranges("\u4e2d\u6587\u5b57\u6570"))
    }

    @Test
    fun noGapsAroundPunctuation() {
        assertEquals(listOf(0..0), ranges("\u4e2d\u6587\uff0c\u5b57"))
    }

    @Test
    fun noGapsAroundLatinAndDigits() {
        assertEquals(emptyList<IntRange>(), ranges("App123"))
        assertEquals(emptyList<IntRange>(), ranges("\u8bfbPDF"))
        assertEquals(listOf(1..1), ranges("a\u4e2d\u6587b"))
    }

    @Test
    fun kanaCounted() {
        assertEquals(listOf(0..0, 1..1, 2..2), ranges("かなカナ"))
    }

    @Test
    fun surrogatePairsStayWhole() {
        val text = "𠀀𠀁" // 𠀀𠀁
        assertEquals(listOf(0..1), ranges(text))
    }

    @Test
    fun clampedToLineWindow() {
        val text = "\u4e00\u4e8c\u4e09\u56db\u4e94"
        assertEquals(listOf(1..1, 2..2), cjkGapRanges(text, 1, 4))
    }
}
