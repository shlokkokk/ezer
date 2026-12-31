package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.screen.uistate.DescribedTarget as OldTarget
import com.shlok.ezer.core.screen.uistate.ElementQuery as OldQuery

class DescribedTargetOldNewTest {
    private val r = Random(3)

    private fun element(i: Int): UiElement {
        val edit = r.nextInt(4) == 0
        val x = r.nextInt(900)
        val y = r.nextInt(900)
        return UiElement(
            "@e$i", listOf("button", "Button", "edit", "text").random(r), WORDS.random(r), x, y, listOf(x, y, x + 50, y + 20), null, r.nextBoolean(), edit, false,
            placeholder = WORDS.random(r).takeIf { edit || r.nextInt(8) == 0 }, states = if (r.nextInt(5) == 0) setOf(UiStates.DISABLED) else emptySet(),
        )
    }

    @Test fun theSameElementIsMeant() {
        repeat(20_000) {
            val screen = List(r.nextInt(8), ::element)
            val text = WORDS.random(r)
            val role = listOf(null, null, "button", " EDIT ", "").random(r)
            for (field in listOf(false, true)) {
                assertEquals("$text $role $field $screen", OldTarget.match(screen, OldQuery(text, role, field)).toString(), DescribedTarget.match(screen, ElementQuery(text, role, field)).toString())
                for (e in screen) assertEquals(OldTarget.usable(e, field), DescribedTarget.usable(e, field))
            }
            for (e in screen) assertEquals(OldTarget.neighbour(e, screen), DescribedTarget.neighbour(e, screen))
        }
    }

    /** Before, the text of a password field could be shown to tell two buttons apart. */
    @Test fun thePasswordNextToAButtonIsNotGivenAway() {
        val button = UiElement("@e1", "button", "OK", 10, 10, listOf(0, 0, 20, 20), null, true, false, false)
        val password = UiElement("@e2", "edit", "hunter2", 20, 20, listOf(10, 10, 30, 30), null, true, true, false, secret = true)
        val title = UiElement("@e3", "text", "Sign in", 500, 500, listOf(490, 490, 510, 510), null, false, false, false)
        assertEquals("Sign in", DescribedTarget.neighbour(button, listOf(button, password, title)))
        assertTrue(DescribedTarget.neighbour(button, listOf(button, password)) == null)
    }

    private companion object { val WORDS = listOf("Send", "send ", "Send  now", "Send now", "SEND\nNOW", "Search", "12:30", "", " ", "Resend", "Ok", "İstanbul", "istanbul") }
}
