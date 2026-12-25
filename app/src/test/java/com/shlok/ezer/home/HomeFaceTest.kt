package com.shlok.ezer.home

import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.settings.RecommendedTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFaceTest {
    private val chats = listOf(
        ConversationSummary("old", "Old trip", 1), ConversationSummary("a", "Text Nora", 5), ConversationSummary("b", "Doctor", 4),
        ConversationSummary("gone", "Archived", 9, archivedAt = 9), ConversationSummary("c", "", 8), ConversationSummary("d", "Rent", 3),
    )
    private val working = TaskState.Running(1, "")
    private val asking = TaskState.WaitingInput("Which one?")

    private fun face(titles: Boolean, vararg tasks: Pair<String, TaskState>) =
        HomeFace.of("Jarvis", titles, tasks.toList(), chats, listOf(RecommendedTask("1", "Morning news", "Read me the news"), RecommendedTask("2", "Other", "x")))

    @Test fun titlesStayInsideUnlessAsked() {
        val face = face(false, "a" to working)
        assertNull(face.task!!.title)
        assertTrue(face.chats.isEmpty())
        assertFalse("No title anywhere", listOf("Nora", "Doctor", "trip").any { it in face.toString() })
        assertEquals("Text Nora", face(true, "a" to working).task!!.title)
    }

    @Test fun theLastChatsWithoutArchivedAndUnnamed() =
        assertEquals(listOf("a", "b", "d"), face(true).chats.map { it.id })

    @Test fun aTaskThatWaitsComesFirst() {
        val face = face(true, "b" to asking, "a" to working, "d" to TaskState.Succeeded("Done"))
        assertEquals("b", face.task!!.id)
        assertTrue(face.task!!.needsUser)
        assertEquals("The finished one does not count", 1, face.task!!.others)
        assertNull(face(true, "d" to TaskState.Succeeded("Done"), "a" to TaskState.Idle).task)
    }

    @Test fun aRunningTaskChangesNothingWhileItWorks() =
        assertEquals("So the widget is not drawn again for each step", face(true, "a" to working), face(true, "a" to TaskState.Running(7, "other", preview = "text")))

    @Test fun theFirstSavedTaskIsTheFavourite() = assertEquals(HomeFace.Favourite("Morning news", "Read me the news"), face(false).favourite)
}
