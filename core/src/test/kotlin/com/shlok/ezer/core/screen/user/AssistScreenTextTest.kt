package com.shlok.ezer.core.screen.user

import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistScreenTextTest {
    @Test fun linesUseCentresOnTheZeroTo999GridAndSkipSecretsAndOffscreen() {
        val texts = listOf(
            AssistText("Them: What time tomorrow?", 0, 400, 500, 500),
            AssistText("Me: Ten", 600, 600, 1000, 700),
            AssistText("hunter2", 0, 800, 1000, 900, secret = true),
            AssistText("Earlier messages", 0, -300, 1000, -200),
        )
        val (lines, ocr) = AssistScreenText.lines(texts, width = 1001, height = 2001)
        assertEquals(listOf(ScreenLine("Them: What time tomorrow?", 250, 225), ScreenLine("Me: Ten", 799, 325)), lines)
        assertEquals(false, ocr)
    }

    @Test fun emptyStructureTakesRecognisedText() {
        val ocr = listOf(VisibleTextLine("Pay now", listOf(100, 500, 300, 520)))
        val (lines, fromOcr) = AssistScreenText.lines(emptyList(), 1080, 2400, ocr)
        assertEquals(listOf(ScreenLine("Pay now", 200, 510)), lines)
        assertTrue(fromOcr)
    }
}
