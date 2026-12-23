package com.shlok.ezer.capsule.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PageAskTitleTest {
    @Test fun shortTitlesStayAsTheyAre() {
        assertEquals("\u8fd9\u4e00\u9875\u8bb2\u4e86\u4ec0\u4e48", pageAskTitle("\u8fd9\u4e00\u9875\u8bb2\u4e86\u4ec0\u4e48"))
        assertEquals("", pageAskTitle(null))
        assertEquals("\u5b57".repeat(16), pageAskTitle("\u5b57".repeat(16)))
    }

    @Test fun aLongTitleIsCutToSixteenUnits() {
        assertEquals("\u5b57".repeat(16), pageAskTitle("\u5b57".repeat(20)))
    }

    @Test fun aTitleIsNotCutInsideAnEmoji() {
        assertEquals("\u5b57".repeat(15), pageAskTitle("\u5b57".repeat(15) + "🎉\u540e\u9762\u8fd8\u6709"))
        assertEquals("\u5b57".repeat(14) + "🎉", pageAskTitle("\u5b57".repeat(14) + "🎉\u540e\u9762\u8fd8\u6709"))
    }
}
