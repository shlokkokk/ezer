package com.shlok.ezer.task

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeDraft
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeDrafter
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeStage
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.knowledge.AppKnowledgeFiles
import com.shlok.ezer.settings.MemorySwitches
import com.shlok.ezer.strings.EnglishStrings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppKnowledgeWiringTest {
    @get:Rule val texts = EnglishStrings()

    @get:Rule val tmp = TemporaryFolder()
    private val knowledge = KnowledgeStore(KnowledgeStore.loadBundled())
    private val facts = "- the search box at the top of home opens the search page,results split into items and users tabs."
    private val more = "$facts\n- “mine”in the page“my posts”list my own listed items."
    private val unreviewed = TaskState.Succeeded("viewed", verified = false, reviewed = false)

    private fun runEvents(trial: Boolean = false, steps: Int = 5): List<RunEvent> {
        val out = mutableListOf<RunEvent>(RunEvent.Observed(1, 1, "marketplace home", place = Place.app("com.google.android.youtube")))
        listOf("phone_launch_app", "phone_tap", "phone_tap", "phone_scroll", "phone_tap").take(steps).forEachIndexed { i, name ->
            out += RunEvent.ModelReply((i + 2).toLong(), i + 1, "", name,
                if (i == 0) """{"package":"com.google.android.youtube"}""" else """{"x":500,"y":500}""", null, null, null)
            out += RunEvent.ToolResult((i + 20).toLong(), i + 1, name, """{"ok":true}""", true, null)
        }
        if (trial) out += RunEvent.State(99, "knowledge_trial_used", "youtube")
        out += RunEvent.TaskEnded(100, "succeeded", "done")
        return out
    }

    private fun aftermath(events: List<RunEvent>, end: TaskState = unreviewed, outcome: RunOutcome = RunOutcome.Done, origin: RunOrigin = RunOrigin.Ui) =
        RunAftermath("c1", "r1", "check the marketplace", end, emptyList(), emptyList(), emptyList(), emptySet(), knownTools(), { events },
            origin = origin, knowledge = knowledge, outcome = outcome)

    private var seq = 0
    private fun learning(files: AppKnowledgeFiles, model: TextModel, learn: Boolean = true) = RunLearning(MemorySwitches(learnSkills = learn), null, MapSkills(),
        GuideCatalog.loadBundled(), null, null, { "d${++seq}" }, appDrafter = AppKnowledgeDrafter(model), appDrafts = files)

    
    @Test fun draftGoesStraightToTrialThenDoneTrialVerifies() = runBlocking {
        val files = AppKnowledgeFiles(tmp.root)
        val learning = learning(files, TextModel(facts))
        val notes = learning.learn(aftermath(runEvents()))
        assertEquals(AppKnowledgeStage.Trial, files.all().single().stage)
        assertTrue(notes.skillNotes.isEmpty())
        assertTrue(files.notes().getValue("youtube").trial)
        learning.learn(aftermath(runEvents(trial = true, steps = 1)))
        assertEquals(AppKnowledgeStage.Verified, files.all().single().stage)
    }

    @Test fun failedRunLearnsALessonAndLaterRevisionReplaces() = runBlocking {
        val files = AppKnowledgeFiles(tmp.root)
        val gaveUp = TaskState.Failed("not found“my posts”entry", FailKind.GaveUp)
        learning(files, TextModel(facts)).learn(aftermath(runEvents(steps = 3), gaveUp, RunOutcome.Unknown))
        val first = files.all().single()
        assertTrue(first.lesson)
        assertEquals(AppKnowledgeStage.Trial, first.stage)
        learning(files, TextModel(more)).learn(aftermath(runEvents()))
        val revision = files.all().single { it.id != first.id }
        assertEquals(first.id, revision.revises)
        assertEquals(AppKnowledgeStage.Trial, revision.stage)
    }

    
    @Test fun draftsLeftByAnOlderVersionGoToTrialAndStopBlockingNewOnes() = runBlocking {
        val dir = tmp.newFolder()
        val older = AppKnowledgeFiles(dir)
        assertTrue(older.putPending(AppKnowledgeDraft("old", "youtube", "com.google.android.youtube", facts, "r0", AppKnowledgeStage.Draft, 1)))
        assertTrue(older.notes().isEmpty())

        val files = AppKnowledgeFiles(dir)
        val model = TextModel(more)
        learning(files, model).learn(aftermath(runEvents()))
        assertEquals(AppKnowledgeStage.Trial, files.all().single { it.id == "old" }.stage)
        assertEquals("old", files.all().single { it.id != "old" }.revises)
        assertTrue(model.requests.isNotEmpty())
    }

    @Test fun notLearnedWhenOffCancelledOrNotFromChat() = runBlocking {
        for ((a, learn) in listOf(
            aftermath(runEvents()) to false,
            aftermath(runEvents(), TaskState.Cancelled, RunOutcome.Unknown) to true,
            aftermath(runEvents(), origin = RunOrigin.Trigger) to true,
        )) {
            val files = AppKnowledgeFiles(tmp.newFolder())
            val model = TextModel(facts)
            learning(files, model, learn).learn(a)
            assertTrue(files.all().isEmpty() && model.requests.isEmpty())
        }
    }
}
