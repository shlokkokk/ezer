package com.shlok.ezer.task

import com.shlok.ezer.chat.ConversationAccessAdapter
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.contracts.SharedAttachment
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ParentChatNewsTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = EnglishStrings()

    private val key = "plan:2026-12-05T08:00"
    private val store by lazy {
        ConversationStore(tmp.newFolder()).apply {
            append("chat", Turn("every morning, tell me the weather", "Set for 8:00", "desk", deskTasks = listOf("task")))
            setDeskParent("task", "chat")
            append("task", Turn("every morning, tell me the weather", "Set for 8:00", "succeeded"))
        }
    }
    private val news by lazy { ParentChatNews(ConversationAccessAdapter(store)) }

    @Test fun whatAPlanFoundOutIsToldInTheChatItWasMadeIn() {
        val files = listOf(SharedAttachment("week.pdf", 12, "/workspace/week.pdf"))
        assertTrue(news.ended("task", key, "tell me the weather", TaskState.Succeeded("Sunny, 21 degrees"), null, files))

        val (said, kept) = store.records("chat").last()
        assertEquals("Sunny, 21 degrees", said.outcome)
        assertEquals("", said.userText)
        assertEquals(DeskTurn.REPORT_STATUS, said.status)
        assertEquals(listOf("task"), said.deskTasks)
        assertEquals(listOf("week.pdf"), kept.map { it.name })
        assertEquals(1, store.turns("task").size)
    }

    @Test fun theSameRunIsToldOnceAndTheNextOneAgain() {
        assertTrue(news.ended("task", key, "weather", TaskState.Succeeded("Sunny"), null, emptyList()))
        assertFalse(news.ended("task", key, "weather", TaskState.Succeeded("Sunny"), null, emptyList()))
        assertTrue(news.ended("task", "plan:2026-12-06T08:00", "weather", TaskState.Succeeded("Sunny"), null, emptyList()))
        assertEquals(listOf("Set for 8:00", "Sunny", "Sunny"), store.turns("chat").map { it.outcome })
    }

    @Test fun aFailureNamesThePlan() {
        assertTrue(news.ended("task", key, "tell me the weather", TaskState.Failed("No internet", FailKind.Environment), null, emptyList()))
        val said = store.turns("chat").last().outcome
        assertTrue(said, "tell me the weather" in said && "No internet" in said)
        assertTrue(news.tellAbout("task", "reminder:$key", "Reminder", "Call the dentist"))
        assertTrue("Call the dentist" in store.turns("chat").last().outcome)
    }

    @Test fun aLongGoalIsCutInTheName() {
        news.tellAbout("task", key, "a".repeat(400) + "\nsecond line", "did not start")
        assertTrue(store.turns("chat").last().outcome.length < 120)
    }

    @Test fun stoppingItYourselfIsNoNews() {
        assertFalse(news.ended("task", key, "weather", TaskState.Cancelled, null, emptyList()))
        assertFalse(news.ended("task", key, "weather", TaskState.Succeeded("  "), null, emptyList()))
        assertEquals(1, store.turns("chat").size)
    }

    @Test fun aDeletedChatStaysDeletedAndAPlanWithoutOneIsQuiet() {
        store.append("own", Turn("water the plants", "ok", "succeeded"))
        assertFalse(news.tell("own", key, "Water them"))
        store.delete("chat")
        assertFalse(news.tell("task", key, "Sunny"))
        assertFalse(store.exists("chat"))
    }
}
