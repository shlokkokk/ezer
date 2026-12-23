package com.shlok.ezer.capsule

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.CurrentChat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CapsuleIdleTest {
    @get:Rule val tmp = TemporaryFolder()

    private val recent = CardView.Chat("c-old", title = "book tickets")

    @Test fun noRecordFallsBackToTheMostRecentConversation() {
        assertEquals(recent, CapsuleIdle.chat(null, recent))
        assertEquals(CardView.Chat(null), CapsuleIdle.chat(null, null))
    }

    @Test fun aBrandNewConversationIsAFreshCard() {
        val card = CapsuleIdle.chat(CurrentChat.Fresh, recent)
        assertEquals(CardView.Chat(null, fresh = true), card)
        assertEquals(null, card.target)
    }

    @Test fun theConversationOnScreenWins() {
        val asked = mutableListOf<String>()
        val card = CapsuleIdle.chat(CurrentChat.Open("c-new"), recent) { id -> asked += id; "track the parcel" }
        assertEquals(CardView.Chat("c-new", title = "track the parcel", current = true), card)
        assertEquals(listOf("c-new"), asked)
        assertEquals(true, card.current)
    }

    
    @Test fun aConversationWithoutATitleIsStillContinued() {
        val card = CapsuleIdle.chat(CurrentChat.Open("c-new"), recent) { null }
        assertEquals(CardView.Chat("c-new", title = null, current = true), card)
        assertEquals("c-new", card.target)
    }

    
    @Test fun aConversationStartedInTheCapsuleBecomesCurrent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.setCurrent(CurrentChat.Open("c-app"))
        CapsuleIdle.started(store, "c-capsule")
        assertEquals("c-capsule", CapsuleIdle.chat(store.currentChat(), recent).target)
        assertEquals(CurrentChat.Open("c-capsule"), ConversationStore(dir).currentChat())
    }
}
