package com.shlok.ezer.capsule

import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.core.engine.screen.user.UserScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CardDraftsTest {
    private val screen = PendingScreen(CapturedScreen(null, UserScreen("", 0L, "com.android.settings", "Settings")), null)
    private val drafts = CardDrafts()

    @Test fun wordsStayWithTheTaskTheyWereTypedFor() {
        var ui = drafts.moveTo("a", CardInputUi())
        ui = drafts.moveTo("b", ui.copy(open = true, draft = "also buy milk", screen = screen))
        assertEquals(CardInputUi(), ui)
        ui = drafts.moveTo("a", ui.copy(draft = "at seven"))
        assertEquals("also buy milk", ui.draft)
        assertSame(screen, ui.screen)
        assertFalse(ui.open)
        assertEquals("at seven", drafts.moveTo("b", ui).draft)
    }

    @Test fun theSameCardKeepsItsInputAsItIs() {
        val ui = CardInputUi(open = true, draft = "x")
        drafts.moveTo("a", CardInputUi())
        assertSame(ui, drafts.moveTo("a", ui))
    }

    @Test fun nothingTypedLeavesNothingBehind() {
        drafts.moveTo("a", CardInputUi())
        drafts.moveTo("b", CardInputUi(open = true, draft = "  "))
        assertEquals(CardInputUi(), drafts.moveTo("a", CardInputUi()))
    }

    @Test fun aDeletedChatTakesItsWordsWithItButNotTheOnesOnTheCard() {
        drafts.moveTo("a", CardInputUi())
        drafts.moveTo("b", CardInputUi(draft = "old"))
        drafts.forget("a")
        drafts.forget("b")
        val ui = CardInputUi(draft = "still here")
        assertSame(ui, drafts.moveTo(null, ui))
        assertEquals("", drafts.moveTo("a", ui).draft)
    }

    @Test fun closingTheCardKeepsWordsAndDropsScreenshots() {
        drafts.moveTo("a", CardInputUi())
        drafts.moveTo("b", CardInputUi(draft = "words", screen = screen))
        drafts.moveTo("c", CardInputUi(screen = screen))
        drafts.cardClosed()
        assertNull(drafts.moveTo("b", CardInputUi()).screen)
        val a = drafts.moveTo("a", CardInputUi())
        assertEquals("words", a.draft)
        assertNull(a.screen)
    }

    @Test fun wordsTakenAlongStayOnTheCard() {
        val ui = CardInputUi(draft = "x")
        drafts.moveTo("a", CardInputUi())
        drafts.carryTo(null)
        assertSame(ui, drafts.moveTo(null, ui))
    }
}
