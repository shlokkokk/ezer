package com.shlok.ezer.capsule

import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.core.engine.screen.user.UserScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CardInputUiTest {
    private val screen = PendingScreen(CapturedScreen(null, UserScreen("", 0L, "com.android.settings", "Settings")), null)

    @Test fun collapsingKeepsTheDraftButClosesTheFieldAndDropsTheScreen() {
        val ui = CardInputUi(open = true, draft = "for me take this", screen = screen).collapsed()
        assertEquals("for me take this", ui.draft)
        assertFalse(ui.open)
        assertNull(ui.screen)
    }

    @Test fun spokenTextFollowsTheDraft() {
        assertEquals("for me take this text send to Xiao Wang", CardInputUi(draft = "for me take this text").withSpoken("send to Xiao Wang").draft)
        assertEquals("send it to Tom", CardInputUi(draft = "send it").withSpoken("to Tom").draft)
        assertEquals("send to Xiao Wang", CardInputUi().withSpoken("send to Xiao Wang").draft)
    }

    @Test fun spokenTextKeepsTheAttachedScreen() {
        assertSame(screen, CardInputUi(draft = "", screen = screen).withSpoken("how to reply to this").screen)
    }
}
