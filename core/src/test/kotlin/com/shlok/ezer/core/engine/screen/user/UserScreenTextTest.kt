package com.shlok.ezer.core.engine.screen.user

import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import org.junit.Assert.assertEquals
import org.junit.Test

class UserScreenTextTest {
    @Test fun aSecretAtTheEndOfALineThatIsReadWithItStaysSecret() {
        val field = AssistText("", 500, 1000, 1000, 1100, secret = true)
        val read = listOf(VisibleTextLine("Password hunter2", listOf(300, 505, 900, 545)), VisibleTextLine("Forgot it?", listOf(300, 700, 500, 720)))
        assertEquals(listOf("Forgot it?"), AssistScreenText.lines(listOf(field), 1000, 2000, read).first.map { it.text })
    }
}
