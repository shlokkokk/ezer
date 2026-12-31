package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.engine.agent.batch.BatchRunner
import com.shlok.ezer.core.engine.agent.batch.BatchStep
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.ActionPass
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ToolExecution
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the entry for steps knows better than the one before it. Everything else is compared in WholeLifeOldNewTest. */
@OptIn(ExperimentalCoroutinesApi::class)
class StepEntryTest {
    private class Chat(var name: String = "Sam Lee", private val blocked: Set<String> = emptySet()) : ScreenPort by FakeScreen() {
        val taps = mutableListOf<String>()
        var app = "com.chat"
        var onTap: suspend () -> Unit = {}
        private fun el(ref: String, role: String, name: String, y: Int, edit: Boolean = false) =
            UiElement(ref, role, name, 500, y, listOf(400, y - 20, 600, y + 20), null, role == "button", edit, false)

        override val appAccess = AppAccessPolicy { AppAccessState(blocked) }
        override suspend fun checkAppAccess() { appAccess.current().denial(app)?.let { throw it } }
        override suspend fun snapshot() = ScreenSnapshot("s1", app, listOf(el("@e1", "text", name, 40), el("@e2", "edit", "Hello", 900, true), el("@e3", "button", "Send", 960), el("@e4", "button", "Emoji", 300)), 1080, 2400)
        override suspend fun peek() = snapshot()
        override suspend fun tapRef(ref: String, snapshotId: String): ActionResult { taps += ref; onTap(); return ActionResult.Ok(changed = true) }
    }

    private class Bench(val scope: TestScope, val chat: Chat, val pacing: OutwardPacing = OutwardPacing.Off) {
        val events = mutableListOf<RunEvent>()
        val tools = toolDispatcher(chat)
        val guards = OperationGuards()
        val entry = ActionExecutor(
            tools, guards, ConfirmationGate(), gate = {}, recorder = ActionRecorder(object : RunSink { override fun event(e: RunEvent) { events += e } }, { scope.currentTime }), pacing = pacing,
        )

        suspend fun tap(ref: String, followUp: FollowUp = FollowUp.NONE) = entry.run(Part.ToolCall("c", "phone_tap", """{"ref":"$ref","snapshotId":"s1"}"""), Origin.Model(1), followUp)
        suspend fun look() = apply { tools.execute(Part.ToolCall("o", "phone_observe", "{}"), ActionPass(), 1, null) }
    }

    private val yes = JsonPrimitive(true)

    @Test fun `a send that hangs says that it may have gone out, and the next one keeps its distance`() = runTest {
        val b = Bench(this, Chat().apply { onTap = { awaitCancellation() } }, OutwardPacing.human(Random(1))).look()
        val out = b.tap("@e3") as ActionOutcome.Ran
        assertEquals(yes, out.content[Refusals.MAYBE])
        assertTrue(b.pacing.waitBefore("com.chat", currentTime) > 0)
        // A step that sends nothing just did not finish.
        assertNull((b.tap("@e4") as ActionOutcome.Ran).content[Refusals.MAYBE])
    }

    @Test fun `two steps at once are made one after the other`() = runTest {
        var inside = 0
        var most = 0
        val b = Bench(this, Chat().apply { onTap = { most = maxOf(most, ++inside); delay(50); inside-- } }).look()
        List(3) { launch { b.tap("@e4") } }.forEach { it.join() }
        assertEquals(3 to 1, b.chat.taps.size to most)
    }

    @Test fun `another chat that came up during the wait between two sends gets nothing`() = runTest {
        for (moved in listOf(true, false)) {
            val b = Bench(this, Chat(), OutwardPacing.human(Random(1))).look()
            b.tap("@e3")
            val first = b.chat.taps.size
            launch { delay(1_000); if (moved) b.chat.name = "Nora Lee" }
            val out = b.tap("@e3") as ActionOutcome.Ran
            assertEquals(if (moved) JsonPrimitive("screen_changed_while_waiting") else null, out.content["error"])
            assertEquals(if (moved) first else first + 1, b.chat.taps.size)
        }
    }

    @Test fun `a step that led into a blocked app counts as made, also in a batch`() = runTest {
        val b = Bench(this, Chat(blocked = setOf("com.bank")).apply { onTap = { app = "com.bank" } }).look()
        val alone = b.tap("@e4") as ActionOutcome.Refused
        assertEquals("app_blocked" to Happened.Yes, alone.code to alone.happened)
        assertEquals(yes, alone.content["executed"])

        b.chat.app = "com.chat"
        val step = BatchStep("phone_tap", """{"ref":"@e4","snapshotId":"s1"}""")
        val told = BatchRunner(b.tools, b.guards, b.entry).run(listOf(step, step), "c").content
        assertEquals(yes, ((told["steps"] as JsonArray).single() as JsonObject)["executed"])
        assertFalse("$told", "was not run (" in told.toString())
        assertEquals(2, b.chat.taps.size)
    }

    @Test fun `a send that led into a blocked app still keeps the next one at a distance`() = runTest {
        val b = Bench(this, Chat(blocked = setOf("com.bank")).apply { onTap = { app = "com.bank" } }, OutwardPacing.human(Random(1))).look()
        b.tap("@e3")
        assertTrue(b.pacing.waitBefore("com.chat", currentTime) > 0)
    }

    @Test fun `a question that was broken off stays on record`() = runTest {
        val b = Bench(this, Chat()).look()
        val out = b.tap("@e4", object : FollowUp { override suspend fun resolve(exec: ToolExecution): ToolExecution? = null })
        assertTrue(out is ActionOutcome.Cancelled)
        assertTrue("cancelled" in b.events.filterIsInstance<RunEvent.ToolResult>().single().resultJson)
    }

    @Test fun `a time limit inside a tool is a failed step and no stop`() = runTest {
        val b = Bench(this, Chat().apply { onTap = { withTimeout(100) { awaitCancellation() } } }).look()
        val out = b.tap("@e3") as ActionOutcome.Ran
        assertEquals(JsonPrimitive(false), out.content["ok"])
        assertEquals(yes, out.content[Refusals.MAYBE])
    }

    @Test fun `a picture that could not be saved has no number`() {
        fun saving(save: (Int, ByteArray) -> Unit) = ActionRecorder(RunSink.NONE, saveScreen = save)
        assertNull(saving { _, _ -> error("disk full") }.saveFrame(byteArrayOf(1)))
        assertEquals(1, saving { _, _ -> }.saveFrame(byteArrayOf(1)))
    }
}
