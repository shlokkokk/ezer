package com.shlok.ezer.task

import com.shlok.ezer.capsule.CapsuleCards
import com.shlok.ezer.capsule.CapsuleKind
import com.shlok.ezer.capsule.CapsuleRun
import com.shlok.ezer.capsule.CardContent
import com.shlok.ezer.capsule.CardRun
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.chat.ui.ChatCopy
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class QueuedStateTest {
    @get:Rule val texts = EnglishStrings()

    private val why = "queued:ahead of it there are 1 tasks"
    private val queued = TaskState.Held(GateReason.queued(why))

    @Test fun queuedIsNotResumable() {
        assertFalse(queued.reason.resumable)
        assertFalse(queued.reason.needsYou)
    }

    @Test fun chatCardShowsQueuedNotPaused() {
        val ex = ChatViewModel.reduce(Exchange("book a meeting room", emptyList(), ExchangeStatus.Working, live = true), queued)
        assertEquals(ExchangeStatus.Queued(why), ex.status)
        assertEquals("Queued" to ChatCopy.Tone.Accent, ChatCopy.subtitle(ex, null))
    }

    @Test fun chatCardOffersContinueOnlyWhenResumable() {
        val ex = Exchange("x", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals(ExchangeStatus.Paused("moved away", true), ChatViewModel.reduce(ex, TaskState.Held(TaskGate.paused("moved away"))).status)
        assertEquals(ExchangeStatus.Paused("please choose", false), ChatViewModel.reduce(ex, TaskState.Held(TaskGate.userStep("please choose"))).status)
    }

    @Test fun notificationSaysQueued() {
        assertEquals("Queued" to why, TaskService.describe(queued))
        assertEquals("Paused" to "moved away", TaskService.describe(TaskState.Held(TaskGate.paused("moved away"))))
    }

    @Test fun capsuleCardHasNoContinue() {
        assertEquals(CardContent.Held(why, false), CapsuleCards.content(CardRun(CapsuleRun("a", "c-a", queued, goal = "book a meeting room"), CapsuleKind.Held, "")))
    }
}
