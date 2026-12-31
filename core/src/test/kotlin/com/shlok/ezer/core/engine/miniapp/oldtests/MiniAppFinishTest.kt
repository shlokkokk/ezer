package com.shlok.ezer.core.engine.miniapp.oldtests

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.miniapp.LocalMiniAppPort
import com.shlok.ezer.core.engine.miniapp.MiniAppSaver
import com.shlok.ezer.core.engine.miniapp.MiniAppStore
import com.shlok.ezer.core.miniapp.*
import com.shlok.ezer.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.shlok.ezer.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.vision.LocScreen
import com.shlok.ezer.core.testing.answerReply
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MiniAppFinishTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askEzer(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    private fun call(id: String, name: String, args: String) =
        ModelReply(listOf(Part.ToolCall(id, name, args)), StopReason.ToolUse, null)

    private fun endNotDone(id: String, message: String) = call(id, "end_not_done", """{"message":"$message"}""")

    private fun add(id: String, app: String) = call(id, "miniapp_run", """{"id":"$app","action":"add","params":{"amount":32,"note":"Lunch"}}""")

    private fun ledger() =
        store.create(parseManifest(LEDGER_JSON).getOrThrow(), mapOf("ui/index.html" to LEDGER_HTML.toByteArray()), AppOrigin.Own, null).id

    private fun run(vararg replies: ModelReply): Pair<FakeModel, TaskState> = runWithin(null, *replies)

    
    private fun runWithin(maxSteps: Int?, vararg replies: ModelReply): Pair<FakeModel, TaskState> {
        val spec = RunSpec(RunId("r1"), "Lunch cost 32", "conv-1", provenance = RunProvenance(RunOrigin.Ui))
        val model = FakeModel(*replies)
        val tools = toolDispatcher(LocScreen(), runSpec = spec, miniapps = port)
        val loop = if (maxSteps == null) AgentLoop(model, tools, "B") else AgentLoop(model, tools, "B", maxSteps = maxSteps)
        val end = runBlocking { loop.run(spec.goal) }
        return model to end
    }

    private fun nudged(model: FakeModel, request: Int) =
        model.requests[request].flatMap { it.parts }.filterIsInstance<Part.Text>().any { Feedback["loop.end_not_done_after_change"] in it.text }

    @Test fun endNotDoneRightAfterAWriteIsQuestionedOnceAndTheAnswerStands() {
        val app = ledger()
        val (model, end) = run(add("c1", app), endNotDone("c2", "The task is done; no need to end it as failed."), answerReply("Logged in the ledger: lunch 32 dollars"))
        assertTrue("Reminded once", nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals("Logged in the ledger: lunch 32 dollars", (end as TaskState.Succeeded).answer)
    }

    @Test fun callingItAgainEndsAsNotDone() {
        val app = ledger()
        val (model, end) = run(add("c1", app), endNotDone("c2", "There is no budget feature"), endNotDone("c3", "There is no budget feature"))
        assertEquals(3, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    @Test fun aFailedCallAfterTheWriteEndsAtOnce() {
        val app = ledger()
        val (model, end) = run(add("c1", app),
            call("c2", "miniapp_run", """{"id":"$app","action":"nope","params":{}}"""),
            endNotDone("c3", "There is no such action"))
        assertEquals(3, model.requests.size)
        assertFalse(nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    @Test fun withoutAMiniAppWriteNothingChanges() {
        val (model, end) = run(endNotDone("c1", "Cannot do it"))
        assertEquals(1, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    @Test fun questionedOnTheLastStepTheCloseoutAnswerStands() {
        val app = ledger()
        val (model, end) = runWithin(2, add("c1", app), endNotDone("c2", "The task is done; no need to end it as failed."), answerReply("Logged in the ledger: lunch 32 dollars"))
        assertTrue("Reminded once", nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals("Logged in the ledger: lunch 32 dollars", (end as TaskState.Succeeded).answer)
    }

    @Test fun endNotDoneAgainInTheCloseoutEndsAsNotDoneWithItsReason() {
        val app = ledger()
        val (model, end) = runWithin(2, add("c1", app), endNotDone("c2", "There is no budget feature"), endNotDone("c3", "There is no budget feature"))
        assertEquals(3, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
        assertTrue((end as TaskState.Failed).reason, "There is no budget feature" in end.reason)
    }
}
