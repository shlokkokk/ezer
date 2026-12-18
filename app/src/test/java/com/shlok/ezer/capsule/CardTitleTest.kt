package com.shlok.ezer.capsule

import org.junit.Assert.assertEquals
import org.junit.Test

class CardTitleTest {
    @Test fun shortTitlesStayAsTheyAre() {
        assertEquals("\u5e2e\u6211\u7ed9\u5f20\u4e09\u53d1\u4e2a\u795d\u798f", cardTitle("\u5e2e\u6211\u7ed9\u5f20\u4e09\u53d1\u4e2a\u795d\u798f"))
        assertEquals("", cardTitle(null))
        assertEquals("\u5b57".repeat(12), cardTitle("\u5b57".repeat(12)))
    }

    @Test fun aLongTitleIsCutToTwelveUnits() {
        assertEquals("\u5b57".repeat(11) + "\u518d…", cardTitle("\u5b57".repeat(11) + "\u518d\u957f\u4e00\u70b9"))
        assertEquals("\u5b57".repeat(12) + "…", cardTitle("\u5b57".repeat(13)))
    }

    @Test fun aTitleIsNotCutInsideAnEmoji() {
        assertEquals("\u5b57".repeat(11) + "…", cardTitle("\u5b57".repeat(11) + "🎉\u751f\u65e5\u5feb\u4e50"))
        assertEquals("\u5b57".repeat(10) + "🎉", cardTitle("\u5b57".repeat(10) + "🎉"))
    }
}
