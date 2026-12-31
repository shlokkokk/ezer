package com.shlok.ezer.knowledge

import com.shlok.ezer.core.engine.knowledge.AppKnowledgeDraft
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeStage
import com.shlok.ezer.core.engine.knowledge.LearnedNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppKnowledgeFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val facts = "- there is a search entry at the top of home.\n- “mine”page has settings."
    private fun draft(id: String, md: String = facts, lesson: Boolean = false, revises: String? = null) =
        AppKnowledgeDraft(id, "qq", "com.tencent.mobileqq", md, "run-$id", AppKnowledgeStage.Draft, 1, lesson = lesson, revises = revises)

    @Test fun draftTrialVerifiedAndArchive() {
        val files = AppKnowledgeFiles(tmp.root)
        assertTrue(files.putPending(draft("d1")))
        assertFalse(files.putPending(draft("d2")))
        assertTrue(files.notes().isEmpty())
        assertTrue(File(tmp.root, "knowledge/app-drafts/d1/APP.md").isFile)
        assertTrue(files.approve("d1"))
        assertTrue(files.notes().getValue("qq").trial)
        assertEquals(facts, files.notes().getValue("qq").text)
        assertEquals(AppKnowledgeStage.Verified, files.recordTrial("qq", true)?.stage)
        assertFalse(files.notes().getValue("qq").trial)
        assertTrue(File(tmp.root, "knowledge/app-drafts/archive").listFiles().orEmpty().isNotEmpty())
    }

    private fun verifiedD1(): AppKnowledgeFiles {
        val files = AppKnowledgeFiles(tmp.root)
        files.putPending(draft("d1")); files.approve("d1"); files.recordTrial("qq", true)
        return files
    }

    @Test fun revisionReplacesTheOneInUseOnceItWorks() {
        val files = verifiedD1()
        assertTrue(files.putPending(draft("d2", "$facts\n- the plus at the top right of messages can create a group.", revises = "d1")))
        assertEquals(facts, files.notes().getValue("qq").text)
        assertTrue(files.approve("d2"))
        assertEquals("d2", files.inUse("qq")?.id)
        assertTrue(files.notes().getValue("qq").let { it.trial && it.text.contains("plus") })
        assertEquals(AppKnowledgeStage.Verified, files.all().single { it.id == "d1" }.stage)
        assertEquals(AppKnowledgeStage.Verified, files.recordTrial("qq", true)?.stage)
        assertEquals(AppKnowledgeStage.Archived, files.all().single { it.id == "d1" }.stage)
        assertEquals("d2", files.inUse("qq")?.id)
    }

    @Test fun badTrialOfRevisionRestoresThePreviousNotes() {
        val files = verifiedD1()
        files.putPending(draft("d2", "$facts\n- the plus at the top right of messages can create a group.", revises = "d1")); files.approve("d2")
        assertEquals(AppKnowledgeStage.Archived, files.recordTrial("qq", false)?.stage)
        assertEquals("d1", files.inUse("qq")?.id)
        assertEquals(LearnedNote(facts, trial = false), AppKnowledgeFiles(tmp.root).notes().getValue("qq"))
        files.putPending(draft("d3", "- other things.", revises = "d1")); files.approve("d3"); files.reject("d3")
        assertEquals("d1", files.inUse("qq")?.id)
    }

    @Test fun staleRevisionIsRefused() {
        val files = verifiedD1()
        assertTrue(files.putPending(draft("r1", "- one.", revises = "d1"))); assertTrue(files.approve("r1"))
        assertFalse(files.putPending(draft("r2", "- two.", revises = "d1")))
        assertTrue(files.putPending(draft("r3", "- three.", revises = "r1")))
        files.reject("r1")
        assertEquals(AppKnowledgeStage.Archived, files.all().single { it.id == "r3" }.stage)
        assertFalse(files.approve("r3"))
        assertEquals("d1", files.inUse("qq")?.id)
        assertTrue(files.putPending(draft("r4", "- four.", revises = "d1")))
    }

    @Test fun badTrialArchivesDraftsThatRevisedIt() {
        val files = verifiedD1()
        files.putPending(draft("r1", "- one.", revises = "d1")); files.approve("r1")
        assertTrue(files.putPending(draft("r2", "- two.", revises = "r1")))
        assertEquals(AppKnowledgeStage.Archived, files.recordTrial("qq", false)?.stage)
        assertEquals(AppKnowledgeStage.Archived, files.all().single { it.id == "r2" }.stage)
        assertFalse(files.approve("r2"))
        assertTrue(files.putPending(draft("r3", "- three.", revises = "d1")))
        assertTrue(files.approve("r3"))
        assertEquals("r3", files.inUse("qq")?.id)
    }

    @Test fun goodTrialKeepsDraftsThatStillMatch() {
        val files = AppKnowledgeFiles(tmp.root)
        files.putPending(draft("a1")); files.approve("a1")
        assertTrue(files.putPending(draft("a2", revises = "a1")))
        assertEquals(AppKnowledgeStage.Verified, files.recordTrial("qq", true)?.stage)
        assertEquals(AppKnowledgeStage.Draft, files.all().single { it.id == "a2" }.stage)
        assertTrue(files.approve("a2"))
    }

    @Test fun failedTrialIsArchivedAndNeverInjected() {
        val files = AppKnowledgeFiles(tmp.root)
        assertTrue(files.putPending(draft("d1")))
        files.approve("d1")
        assertEquals(AppKnowledgeStage.Archived, files.recordTrial("qq", false)?.stage)
        assertTrue(files.notes().isEmpty())
        assertEquals(AppKnowledgeStage.Archived, AppKnowledgeFiles(tmp.root).all().single().stage)
    }

    @Test fun lessonSurvivesOneBadTrial() {
        val files = AppKnowledgeFiles(tmp.root)
        files.putPending(draft("d1", lesson = true)); files.approve("d1")
        assertEquals(AppKnowledgeStage.Trial, files.recordTrial("qq", false)?.stage)
        assertTrue(AppKnowledgeFiles(tmp.root).all().single().lesson)
        assertEquals(AppKnowledgeStage.Archived, files.recordTrial("qq", false)?.stage)
        assertNull(files.inUse("qq"))
    }

    @Test fun olderFullAppMdDraftsInjectOnlyTheirBody() {
        val files = AppKnowledgeFiles(tmp.root)
        files.putPending(draft("d1", "---\nname: qq\npackages: [com.tencent.mobileqq]\n---\n## what is it\nQQ app.")); files.approve("d1")
        assertEquals("## what is it\nQQ app.", files.notes().getValue("qq").text)
    }

    
    @Test fun draftsLeftByAnOlderVersionAreAcceptedWhenTheStoreReopens() {
        val older = AppKnowledgeFiles(tmp.root)
        assertTrue(older.putPending(draft("d1")))
        assertTrue(older.putPending(draft("w1", "- ChatApp.").copy(appName = "chatapp", packageName = "com.tencent.mm")))
        assertTrue(older.notes().isEmpty())

        val reopened = AppKnowledgeFiles(tmp.root)
        assertTrue(reopened.all().all { it.stage == AppKnowledgeStage.Trial })
        assertEquals(setOf("qq", "chatapp"), reopened.notes().keys)
        assertTrue(reopened.notes().values.all { it.trial })
    }

    
    @Test fun leftoverRevisionReplacesTheOneInUseWhileOnTrial() {
        val files = verifiedD1()
        files.putPending(draft("d2", "$facts\n- the plus at the top right of messages can create a group.", revises = "d1"))
        assertEquals(facts, files.notes().getValue("qq").text)

        val reopened = AppKnowledgeFiles(tmp.root)
        assertEquals("d2", reopened.inUse("qq")?.id)
        assertTrue(reopened.notes().getValue("qq").let { it.trial && it.text.contains("plus") })
        assertEquals(AppKnowledgeStage.Verified, reopened.all().single { it.id == "d1" }.stage)
        assertEquals(AppKnowledgeStage.Archived, reopened.recordTrial("qq", false)?.stage)
        assertEquals("d1", reopened.inUse("qq")?.id)
    }
}
