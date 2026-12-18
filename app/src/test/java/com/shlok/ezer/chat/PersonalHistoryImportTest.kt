package com.shlok.ezer.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PersonalHistoryImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun personalFile(files: File, body: String) =
        File(files, "personal/main-v1.json").apply { parentFile!!.mkdirs(); writeText(body) }

    
    @Test fun oldPersonalHistoryBecomesOneOrdinaryConversation() {
        val files = tmp.newFolder("files")
        personalFile(files, """{"messages":[
            {"id":"0","role":"assistant","text":"welcome","at":1},
            {"id":"1","role":"user","text":"check the battery for me","at":10,"taskId":null},
            {"id":"2","role":"assistant","text":"OK, I will check","at":11},
            {"id":"3","role":"assistant","text":"battery level 80%","at":20,"taskId":"t1"},
            {"id":"4","role":"user","text":"thank you","at":30}
        ],"tasks":[{"id":"t1","conversationId":"c1","title":"check the charge","goal":"check the charge","sourceId":"1","at":10}],"summary":"x","covered":0}""")
        File(files, "personal/replays/t1").mkdirs()
        val store = ConversationStore(tmp.newFolder("chats"))

        assertTrue(PersonalHistoryImport.run(files, store, "personal assistant"))

        val turns = store.turns(PersonalHistoryImport.CONVERSATION_ID)
        assertEquals(listOf("check the battery for me", "thank you"), turns.map { it.userText })
        assertEquals("welcome\n\nOK, I will check\n\nbattery level 80%", turns[0].outcome)
        assertEquals(10L, turns[0].atMs)
        assertEquals("personal assistant", store.title(PersonalHistoryImport.CONVERSATION_ID))
        assertFalse(File(files, "personal").exists())
    }

    
    @Test fun runningAgainNeverOverwritesTheImportedConversation() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        personalFile(files, """{"messages":[{"id":"1","role":"user","text":"first time","at":1}]}""")
        PersonalHistoryImport.run(files, store, "personal assistant")
        personalFile(files, """{"messages":[{"id":"1","role":"user","text":"second time","at":1}]}""")

        assertFalse(PersonalHistoryImport.run(files, store, "personal assistant"))
        assertEquals(listOf("first time"), store.turns(PersonalHistoryImport.CONVERSATION_ID).map { it.userText })
        assertFalse(File(files, "personal").exists())
    }

    @Test fun recoveryCopySurvivesImportAndLaterStartupWithoutHistory() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        val history = personalFile(files, """{"messages":[{"role":"user","text":"new record"}]}""")
        val recovery = File(history.path + ".unreadable-111").apply { writeText("old record") }
        val replay = File(files, "personal/replays/t1").apply { mkdirs() }

        assertTrue(PersonalHistoryImport.run(files, store, "personal assistant"))
        assertFalse(history.exists())
        assertFalse(replay.exists())
        assertEquals("old record", recovery.readText())
        assertFalse(PersonalHistoryImport.run(files, store, "personal assistant"))
        assertEquals("old record", recovery.readText())
    }

    @Test fun nothingToImportLeavesConversationsAlone() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        assertFalse(PersonalHistoryImport.run(files, store, "personal assistant"))
        assertFalse(store.exists(PersonalHistoryImport.CONVERSATION_ID))
    }
}
