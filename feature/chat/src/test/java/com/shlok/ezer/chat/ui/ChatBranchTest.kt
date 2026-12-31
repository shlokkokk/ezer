package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.ui.components.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBranchTest {
    private fun exchange(status: ExchangeStatus) = Exchange("ask", emptyList(), status, live = false)

    @Test fun aFinishedAnswerCanBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("ans", null)), exchange(ExchangeStatus.Working))
        assertEquals(0, branchableTurn(exchanges, "r0", blocked = false))
    }

    @Test fun failedAndCancelledTurnsCanBranch() {
        assertEquals(0, branchableTurn(listOf(exchange(ExchangeStatus.Failed("error"))), "r0", blocked = false))
        assertEquals(0, branchableTurn(listOf(exchange(ExchangeStatus.Cancelled())), "r0", blocked = false))
    }

    @Test fun userMessagesSteersAndStatusCardsCannotBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("ans", null)))
        assertNull(branchableTurn(exchanges, "u0", blocked = false))
        assertNull(branchableTurn(exchanges, "m0-steer", blocked = false))
        assertNull(branchableTurn(exchanges, "selectable-answer", blocked = false))
        assertNull(branchableTurn(exchanges, "r", blocked = false))
        assertNull(branchableTurn(exchanges, "r9", blocked = false))
    }

    @Test fun unfinishedTurnsCannotBranch() {
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Working)), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.WaitingUnlock)), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Queued("queueing"))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.NeedsInput("ask", null))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Paused("one moment"))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.NeedsTakeover("payment", "please take over"))), "r0", blocked = false))
    }

    @Test fun aConversationWithARunningTaskCannotBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("ans", null)))
        assertNull(branchableTurn(exchanges, "r0", blocked = true))
    }

    @Test fun onlyUserMessagesCanRetry() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("ans", null)))
        assertEquals(0, retryableTurn(exchanges, "u0", blocked = false))
        assertNull(retryableTurn(exchanges, "r0", blocked = false))
        assertNull(retryableTurn(exchanges, "m0-steer", blocked = false))
        assertNull(retryableTurn(exchanges, "u1", blocked = false))
        assertNull(retryableTurn(exchanges, "u", blocked = false))
        assertNull(retryableTurn(exchanges, "u0", blocked = true))
        assertNull(retryableTurn(listOf(exchange(ExchangeStatus.Done("ans", null)).copy(goal = " ")), "u0", blocked = false))
    }

    
    @Test fun unfinishedTurnsCannotRetry() {
        listOf(
            ExchangeStatus.Working, ExchangeStatus.WaitingUnlock, ExchangeStatus.Queued("queueing"),
            ExchangeStatus.NeedsInput("ask", null), ExchangeStatus.Paused("one moment"), ExchangeStatus.NeedsTakeover("payment", "please take over"),
        ).forEach { status ->
            val exchanges = listOf(exchange(status))
            assertNull(retryableTurn(exchanges, "u0", blocked = false))
            assertFalse(canRetryAt(exchanges, 0, blocked = false))
        }
        assertEquals(0, retryableTurn(listOf(exchange(ExchangeStatus.Failed("error"))), "u0", blocked = false))
        assertEquals(0, retryableTurn(listOf(exchange(ExchangeStatus.Cancelled())), "u0", blocked = false))
    }

    
    @Test fun menuAndActionAgree() {
        val statuses = listOf(ExchangeStatus.Done("ans", null), ExchangeStatus.Working, ExchangeStatus.Queued("queueing"), ExchangeStatus.Cancelled())
        for (status in statuses) for (blocked in listOf(true, false)) for (goal in listOf("ask", " ")) {
            val exchanges = listOf(exchange(status).copy(goal = goal))
            assertEquals(canBranchAt(exchanges, 0, blocked), branchableTurn(exchanges, "r0", blocked) != null)
            assertEquals(canRetryAt(exchanges, 0, blocked), retryableTurn(exchanges, "u0", blocked) != null)
        }
    }

    @Test fun retryTextKeepsOnlyWhatTheUserWrote() {
        assertEquals("edit this for me", retryText("edit this for me"))
        assertEquals(
            "edit this for me",
            retryText("> [Quoting your earlier reply]\n> earlier words\n\nedit this for me"),
        )
        assertEquals("", retryText("Attachment:/workspace/inbox/a.pdf(1 KB)"))
        assertEquals("", retryText("[[screen:s1]]"))
        val page = AttachedPage.compose(AttachedPage.Page("https://a.example/", "page no.", "selected words"), "edit this for me")
        assertEquals("edit this for me", retryText(page))
        assertEquals("check up milk", retryText("check up " + com.shlok.ezer.core.engine.miniapp.PageValues.mark("milk")))
        assertFalse(needsReattach(page))
        assertTrue(needsReattach("[[screen:s1]]\ntake a look for me"))
        assertTrue(needsReattach("look at this\nAttachment:/workspace/inbox/a.pdf(1 KB)"))
        assertFalse(needsReattach("only text"))
    }

    @Test fun editableMessagePartsRoundTripsMetadataWhenEditingWordsAndQuote() {
        val page = AttachedPage.Page("https://example.com/doc", "Docs", "selected")
        val quote = com.shlok.ezer.core.engine.agent.talk.QuoteMessage.Quote(
            com.shlok.ezer.core.engine.agent.talk.QuoteMessage.From.Ezer,
            "earlier answer",
        )
        val inner = com.shlok.ezer.core.engine.agent.talk.AttachmentLines.compose(
            com.shlok.ezer.core.engine.screen.user.UserScreenMessage.compose("s1", "old question"),
            listOf("/workspace/inbox/a.pdf" to "2 KB"),
        )
        val raw = AttachedPage.compose(page, com.shlok.ezer.core.engine.agent.talk.QuoteMessage.compose(quote, inner))

        val parts = EditableMessageParts.parse(raw)
        assertEquals(page, parts.page)
        assertEquals(quote, parts.quote)
        assertEquals(listOf("/workspace/inbox/a.pdf" to "2 KB"), parts.files)
        assertEquals(listOf("s1"), parts.screens)
        assertEquals("old question", parts.words)
        assertTrue(parts.canSave(""))

        val recomposed = parts.compose("updated question", null)
        val reparsed = EditableMessageParts.parse(recomposed)
        assertEquals(page, reparsed.page)
        assertNull(reparsed.quote)
        assertEquals(listOf("/workspace/inbox/a.pdf" to "2 KB"), reparsed.files)
        assertEquals(listOf("s1"), reparsed.screens)
        assertEquals("updated question", reparsed.words)

        val bare = EditableMessageParts.parse(parts.withoutFiles())
        assertEquals(page, bare.page)
        assertEquals(quote, bare.quote)
        assertTrue(bare.files.isEmpty())
        assertEquals(listOf("s1"), bare.screens)
        assertEquals("old question", bare.words)

        val plainParts = EditableMessageParts.parse("plain text")
        assertFalse(plainParts.canSave("   "))
        assertTrue(plainParts.canSave("new text"))
    }
}
