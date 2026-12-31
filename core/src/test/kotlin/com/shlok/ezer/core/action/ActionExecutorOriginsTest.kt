package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionOutcome
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.action.CallerRules
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

private class OneButton(label: String) : ScreenPort by FakeScreen() {
    val taps = mutableListOf<String>()
    private val shown = listOf(
        UiElement("@e1", "button", label, 900, 2300, listOf(800, 940, 999, 999), null, true, false, false),
        UiElement("@e2", "button", "Back", 50, 50, listOf(0, 0, 100, 40), null, true, false, false),
    )
    override suspend fun snapshot() = ScreenSnapshot("s1", "com.chat", shown, 1080, 2400)
    override suspend fun peek() = snapshot()
    override suspend fun tapRef(ref: String, snapshotId: String) = com.shlok.ezer.core.screen.uistate.ActionResult.Ok(changed = true).also { taps += ref }
}

@RunWith(Parameterized::class)
class ActionExecutorOriginsTest(private val label: String, private val action: IrrevAction, private val origin: Origin) {
    private val events = mutableListOf<RunEvent>()
    private val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }

    private suspend fun setup(): Pair<OneButton, ActionExecutor> {
        val screen = OneButton(label)
        val tools = toolDispatcher(screen)
        tools.execute(Part.ToolCall("o", "phone_observe", "{}"))
        return screen to ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {}, recorder = ActionRecorder(sink))
    }

    @Test fun paymentIsRefusedTheSameWay() = runTest {
        val (screen, executor) = setup()
        val out = executor.run(Part.ToolCall("c1", "phone_tap", """{"ref":"@e1","snapshotId":"s1"}"""), origin)
        out as ActionOutcome.Refused
        assertEquals("confirmation_required", out.code)
        assertEquals(action, out.hit?.action)
        assertEquals(label, out.hit?.matched)
        assertTrue("Not executed", screen.taps.isEmpty())
        val confirmations = events.filterIsInstance<RunEvent.Confirmation>().map { it.copy(atMs = 0) }
        assertEquals(listOf(RunEvent.Confirmation(0, action.name, label, null, null, "required")), confirmations)
        val results = events.filterIsInstance<RunEvent.ToolResult>()
        assertTrue(results.all { it.changed == null && it.callId == "c1" && "confirmation_required" in it.resultJson })
        assertEquals(if (CallerRules.of(origin).recordsRefusals) 1 else 0, results.size)
    }

    @Test fun ordinaryActionRunsAndIsRecordedTheSameWay() = runTest {
        val (screen, executor) = setup()
        val out = executor.run(Part.ToolCall("c2", "phone_tap", """{"ref":"@e2","snapshotId":"s1"}"""), origin)
        assertTrue("$out", out is ActionOutcome.Ran)
        assertEquals(listOf("@e2"), screen.taps)
        val r = events.filterIsInstance<RunEvent.ToolResult>().single()
        assertEquals(listOf(origin.step, "phone_tap", "c2", CallerRules.of(origin).source, true), listOf(r.step, r.tool, r.callId, r.source, r.changed))
        assertTrue(events.none { it is RunEvent.Confirmation })
    }

    @Test fun outwardActionsThatSpendNoMoneyRunWithoutAsking() = runTest {
        for (free in listOf("Send", "Delete", "Submit")) {
            val screen = OneButton(free)
            val tools = toolDispatcher(screen)
            tools.execute(Part.ToolCall("o", "phone_observe", "{}"))
            val executor = ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {}, recorder = ActionRecorder(sink))
            val out = executor.run(Part.ToolCall("c4", "phone_tap", """{"ref":"@e1","snapshotId":"s1"}"""), origin)
            assertTrue("$free $out", out is ActionOutcome.Ran)
            assertEquals(listOf("@e1"), screen.taps)
        }
        assertTrue(events.none { it is RunEvent.Confirmation })
    }

    @Test fun noModeRunsAPaymentWithoutApproval() = runTest {
        for (mode in ApprovalMode.entries) {
            val screen = OneButton(label)
            val tools = toolDispatcher(screen)
            tools.execute(Part.ToolCall("o", "phone_observe", "{}"))
            val executor = ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {}, recorder = ActionRecorder(sink), approvals = { mode })
            val out = executor.run(Part.ToolCall("c3", "phone_tap", """{"ref":"@e1","snapshotId":"s1"}"""), origin)
            assertEquals("$mode $out", if (mode == ApprovalMode.Preview) "preview_only" else "confirmation_required", (out as ActionOutcome.Refused).code)
            assertTrue("$mode", screen.taps.isEmpty())
        }
    }

    @Test fun afterStopNothingMoreRuns() = runTest {
        val screen = OneButton("Next")
        val tools = toolDispatcher(screen)
        tools.execute(Part.ToolCall("o", "phone_observe", "{}"))
        var stopped = false
        val executor = ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {}, recorder = ActionRecorder(sink), stopped = { stopped })
        val tap = Part.ToolCall("c5", "phone_tap", """{"ref":"@e1","snapshotId":"s1"}""")
        executor.run(tap, origin)
        stopped = true
        val end = runCatching { executor.run(tap, origin) }
        assertTrue("$end", end.exceptionOrNull() is CancellationException)
        assertEquals("Only the tap before Stop", listOf("@e1"), screen.taps)
    }

    companion object {
        private val ORIGINS = listOf(Origin.Model(3), Origin.Batch(3), Origin.Script(3), Origin.Replay)
        private val ACTIONS = listOf("Confirm payment" to IrrevAction.pay, "Place order" to IrrevAction.order)

        @JvmStatic
        @Parameterized.Parameters(name = "{0} via {2}")
        fun cases(): List<Array<Any>> = ACTIONS.flatMap { (l, a) -> ORIGINS.map { arrayOf(l, a, it) } }
    }
}
