package com.shlok.ezer.core.engine.proactive.oldtests

import com.shlok.ezer.core.engine.proactive.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeShapesTest {
    private fun rec(pkg: String, title: String, text: String) = NoticeRecord("k", pkg, 1, title, text)
    private fun group(at: Long, sender: String, text: String) = NoticeShapes.apply(NoticeRecord(
        "k", "org.chat.any", at, "Parents group: $sender", text, listOf(NoticeMessage(sender, text, at)), conversation = true, group = true, conversationTitle = "Parents group"))

    @Test fun otherAppsAndMessagingStyleAreUntouched() {
        val other = rec("com.shop", "Orders(2 new messages)", "Support: Shipped")
        assertSame(other, NoticeShapes.apply(other))
        val styled = NoticeRecord("k", "org.chat.any", 1, "Group(2 new messages)", "A: B", listOf(NoticeMessage("A", "B", 1)), conversation = true)
        assertSame(styled, NoticeShapes.apply(styled))
    }

    @Test fun messagingStyleGroupsUseTheSystemsConversationName() {
        fun styled(title: String, conv: String?, group: Boolean?, sender: String) = NoticeShapes.apply(NoticeFilter.sanitize(NoticeRecord(
            "k", "org.chat.any", 1, title, "That sentence", listOf(NoticeMessage(sender, "That sentence", 1)), conversation = true, group = group, conversationTitle = conv)))
        val a = styled("Weekend Hikers: Alex Chen", "Weekend Hikers", true, "Alex Chen")
        val b = styled("Weekend Hikers\uFF1ASam Lee", "Weekend Hikers", true, "Sam Lee")
        assertEquals("Weekend Hikers", a.title)
        assertEquals(a.title, b.title)
        assertEquals(true, a.group)
        assertEquals("Alex Chen", a.messages.single().sender)
        assertEquals(true, styled("Weekend Hikers: Alex Chen", "Weekend Hikers", null, "Alex Chen").group)
        assertEquals("Alex Chen", a.sender)
        assertEquals("Sam Lee", b.sender)
        assertEquals("Alex Chen: That sentence", a.said)
        assertNull(styled("Weekend Hikers", "Weekend Hikers", true, "Alex Chen").sender)
        assertNull(styled("Alex Chen: Alex Chen", "Alex Chen", false, "Alex Chen").sender)
        val unsure = styled("Nickname: Alex Chen", "Nickname", false, "Alex Chen")
        assertNull(unsure.group)
        assertEquals("Nickname", unsure.title)
        assertEquals(false, unsure.titleIsSpeaker)
        val nameless = styled("Alex Chen", null, true, "Alex Chen")
        assertEquals("Alex Chen", nameless.title)
        assertTrue(nameless.titleIsSpeaker)
        assertEquals(true, nameless.group)
        val p = styled("Alex Chen", null, false, "Alex Chen")
        assertEquals("Alex Chen", p.title)
        assertEquals(false, p.group)
        assertEquals("Weekend Hikers: Alex Chen", styled("Weekend Hikers: Alex Chen", " \u200B ", true, "Alex Chen").title)
    }

    @Test fun shapedRecordIsWhatEveryConsumerSees() {
        val r = group(10, "Ms. Wang", "Meeting tomorrow")
        val input = NoticeTriage.buildInput(listOf(TriageItem(r)), "English")
        assertTrue(input, "Parents group" in input && "Ms. Wang: Meeting tomorrow" in input && " new message" !in input)
        assertTrue(input, input.lines().contains("chat: group"))
        val hints = NoticeHints()
        hints.sync(listOf(r), mapOf("k" to TriageMark.Done(10, TriageVerdict(TriageDecision.Surface, "why"))), true)
        assertEquals("Parents group" to "Ms. Wang: Meeting tomorrow", hints.state.value.list.single().let { it.title to it.text })
        val buffer = LearnBuffer()
        buffer.capture(r)
        val event = buffer.begin("org.chat.any").single()
        assertEquals("Parents group" to "Ms. Wang: Meeting tomorrow", event.title to event.text)
        assertEquals(true, event.group)
        assertTrue(NoticeLearn.buildInput("org.chat.any", listOf(event), emptyList(), "English").lines().contains("chat: group"))
        val inbox = NoticeInbox()
        inbox.add(r)
        inbox.add(group(20, "Mr. Li", "Got it"))
        // A record that carries its own messages needs no separate history
        assertNull(inbox.snapshot().history["k"])
        assertEquals("Parents group" to "Mr. Li: Got it", inbox.snapshot().records.single().let { it.title to it.said })
        assertEquals(
            ContactIdentity.of("org.chat.any", "k", "Parents group(3 new messages)")!!.id,
            ContactIdentity.of(r.packageName, r.key, r.title)!!.id,
        )
    }
}
