package com.shlok.ezer.core.model

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import org.junit.Assert.assertEquals
import org.junit.Test

class TokenEstimateTest {
    @Test fun hanAndLatin() {
        assertEquals(5, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Text("abcdefgh\u6253\u5F00\u8BBE\u7F6E")), Author.Ezer))))
        val call = Part.ToolCall("c1", "tap", "{}")
        val result = Part.ToolResult("c1", "12345678", isError = false)
        assertEquals(4, TokenEstimate.of(listOf(Message(Role.Assistant, listOf(call), Author.Ezer), Message(Role.Tool, listOf(result), Author.Ezer))))
        assertEquals(0, TokenEstimate.of(emptyList()))
    }

    @Test fun imagesCountFixed() {
        val big = "A".repeat(400_000)
        assertEquals(1000, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image(big)), Author.Ezer))))
        assertEquals(2001, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x"), Part.Text("abcd"), Part.Image("y")), Author.Ezer))))
    }

    @Test fun cjkPunctuationFullWidthKanaHangulCountAsWide() {
        assertEquals(6, TokenEstimate.of("\u3002\uFF0C\uFF21あ\uFF71カ한글"))
        assertEquals(1, TokenEstimate.of("abcd"))
    }

    @Test fun imagesWithSizeCountByPixels() {
        val (w, h) = com.shlok.ezer.core.screen.vision.ModelImage.scaled(1224, 2700)
        assertEquals(580 to 1280, w to h)
        assertEquals(4407, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x", width = 1224, height = 2700)), Author.Ezer))))
        assertEquals(990, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x", width = w, height = h)), Author.Ezer))))
    }
}
