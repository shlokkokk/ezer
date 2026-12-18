package com.shlok.ezer.voicecall

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceCallConversationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val parents = mapOf("task-1" to "main")

    @Test fun `the chat page has a normal chat open,the call follows it`() {
        assertEquals("main", VoiceCallConversation.pick("main", parents::get) { error("should not open a new one") })
    }

    @Test fun `the chat page stays in the task chat dispatched from the foreground,the call goes back to its foreground chat,the earlier call is still there`() {
        assertEquals("main", VoiceCallConversation.pick("task-1", parents::get) { error("should not open a new one") })
    }

    @Test fun `the chat page is a blank new chat,takes the next one,the chat page also stays on this one,it is still the one next time it opens`() {
        var showing: String? = null
        val claim = { "fresh".also { showing = it } }
        val first = VoiceCallConversation.pick(showing, parents::get, claim)
        assertEquals("fresh", first)
        assertTrue(showing == "fresh")
        assertEquals(first, VoiceCallConversation.pick(showing, parents::get) { error("the second time should not open a new one") })
    }

    @Test fun `start a call in the kept child chat after the parent chat is deleted,lands in the child chat without reviving the parent chat`() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("child", "parent")
        assertEquals("parent", VoiceCallConversation.pick("child", store::availableDeskParent) { error("should not open a new one") })

        store.append("parent", Turn("look up trains for me", "sent to the background", "succeeded"))
        store.append("child", Turn("check trains tomorrow morning", "departs at seven", "succeeded"))
        store.delete("parent")

        val picked = VoiceCallConversation.pick("child", store::availableDeskParent) { error("should not open a new one") }
        assertEquals("child", picked)
        store.append(picked, Turn("check the day after tomorrow instead", "looked up", "succeeded"))
        assertFalse(store.exists("parent"))
        assertEquals(listOf("child"), store.list().map { it.id })
    }
}
