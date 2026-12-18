package com.shlok.ezer.core.screen.uistate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LimitNoticeTest {
    private fun el(name: String, editable: Boolean = false) =
        UiElement("@e1", "text", name, 0, 0, listOf(0, 0, 999, 60), null, false, editable, false)
    private fun screen(vararg names: String, dialog: String? = null) = ScreenSnapshot("s", "www.example.com", names.map { el(it) }, 1080, 2400,
        web = WebInfo("https://www.example.com/", "t", "1", 200, dialog = dialog?.let { PageDialog(PageDialog.ALERT, it) }))

    @Test fun newShortLimitTextsAreFound() {
        val before = screen("Job details", "Chat now")
        for (t in listOf("You have reached the daily limit for chats", "You've reached today's limit, come back tomorrow", "Too many attempts, try again later", "You have reached your chat limit", "Daily application limit exceeded",
            "You've reached your daily limit", "Too many requests. Try again tomorrow.")) {
            assertEquals(t, t, LimitNotice.find(before, screen("Job details", "Chat now", t)))
        }
        assertEquals("Daily limit used up", LimitNotice.find(before, screen("Job details", dialog = "Daily limit used up")))
        assertEquals("Limit reached", LimitNotice.find(null, screen("Limit reached")))
    }

    @Test fun oldLongOrUnrelatedTextsAreNot() {
        val faq = screen("Help center", "What to do when the chat limit is reached?")
        assertNull(LimitNotice.find(faq, screen("Help center", "What to do when the chat limit is reached?", "Expand")))
        assertNull(LimitNotice.find(null, screen("Sent", "Network error, try again later", "Message now")))
        assertNull(LimitNotice.find(null, screen("Why is there a daily limit on chats?" + "Info".repeat(80) + "Limit reached already")))
        assertNull(LimitNotice.find(null, ScreenSnapshot("s", "x", listOf(el("Come back tomorrow", editable = true)), 1080, 2400)))
        assertNull(LimitNotice.find(screen("a"), null))
    }
}
