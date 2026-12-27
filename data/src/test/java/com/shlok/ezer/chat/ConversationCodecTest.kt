package com.shlok.ezer.chat

import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.GeneratedAudio
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.core.agent.GeneratedVideo
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.memory.MemoryNote
import com.shlok.ezer.core.engine.memory.NoteKind
import com.shlok.ezer.core.engine.skills.SkillNote
import com.shlok.ezer.core.miniapp.MiniAppMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConversationCodecTest {
    @get:Rule val tmp = TemporaryFolder()

    
    private val legacy = """[
        {"userText":"check the forecast","outcome":"sunny","status":"succeeded","note":"n","runId":"r1","result":"success","verified":true,
         "remoteTaskId":"rt","outcomeSystemType":"sys",
         "memoryNotes":[{"kind":"added","memoryId":"m1","undoToken":"u1"},{"kind":"pending","memoryId":"m2","pendingId":"p2"}],
         "usedMemory":["m3"],"unconfirmed":["x"],"steers":["hurry up"],"interruptedReplies":["half a sentence"],"finishedReplies":["whole sentence"],
         "groups":["g"],"deskTasks":["d1"],"callId":"c1","edited":true,"editHistory":["old"],"keptPage":"h","keptPageClosed":"closed",
         "atMs":1700000000000,
         "audios":[{"path":"/workspace/out/audio/a.mp3","durationMs":1200,"text":"copy draft","atMs":5}],
         "photos":[{"path":"/workspace/out/images/a.png","width":10,"height":20,"prompt":"cat","atMs":6}],
         "videos":[{"path":"/workspace/out/video/a.mp4","durationMs":3000,"width":30,"height":40,"prompt":"dog","atMs":7}],
         "miniapps":[{"id":"app","name":"track spending","batch":2}],
         "skillNotes":[{"text":"learned","draftId":"d"},{"text":"disabled","suspended":"s"}],
         "files":[{"name":"a.txt","size":3,"savedAs":"Ezer/a.txt","uri":"content://a","sha256":"abc"}]},
        {"userText":"old record","status":"failed","files":[{"name":"b.txt"}]},
        {"outcome":"none userText bad turn","status":"failed"},
        "not an object"
    ]"""

    private val expected = Turn(
        "check the forecast", "sunny", "succeeded", note = "n", runId = "r1",
        memoryNotes = listOf(MemoryNote(NoteKind.added, "m1", "u1", null), MemoryNote(NoteKind.pending, "m2", null, "p2")),
        usedMemory = listOf("m3"),
        skillNotes = listOf(SkillNote("learned", draftId = "d"), SkillNote("disabled", suspended = "s")),
        unconfirmed = listOf("x"), result = "success", steers = listOf("hurry up"), interruptedReplies = listOf("half a sentence"),
        finishedReplies = listOf("whole sentence"), groups = listOf("g"), keptPage = "h", keptPageClosed = "closed",
        audios = listOf(GeneratedAudio("/workspace/out/audio/a.mp3", 1200, "copy draft", 5)),
        photos = listOf(GeneratedPhoto("/workspace/out/images/a.png", 10, 20, "cat", 6)),
        videos = listOf(GeneratedVideo("/workspace/out/video/a.mp4", 3000, 30, 40, "dog", 7)),
        miniapps = listOf(MiniAppMark("app", "track spending", 2)),
        atMs = 1700000000000, verified = true, remoteTaskId = "rt", outcomeSystemType = "sys",
        deskTasks = listOf("d1"), callId = "c1", edited = true, editHistory = listOf("old"),
    )
    private val file = SharedFile("a.txt", 3, "Ezer/a.txt", "content://a", "abc")

    @Test fun legacyFileReadsThroughTheStore() {
        val dir = tmp.newFolder()
        File(dir, "old.json").writeText(legacy)
        val records = ConversationStore(dir).records("old")
        assertEquals(listOf(expected to listOf(file), Turn("old record", "", "failed") to listOf(SharedFile("b.txt"))), records)
    }

    @Test fun roundTripKeepsEveryFieldAndOmitsDefaults() {
        val records = listOf(expected to listOf(file), Turn("old record", "", "failed") to emptyList())
        val text = ConversationCodec.encode(records)
        assertEquals(records, ConversationCodec.decode(text))
        assertEquals("""[{"userText":"old record","status":"failed"}]""", ConversationCodec.encode(records.drop(1)))
    }

    @Test fun nonArrayIsUnreadable() {
        assertNull(ConversationCodec.decode("{}"))
    }
}
