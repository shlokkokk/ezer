package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionOutcome
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualControlExecutionTest {
    @Test fun longScriptCanBeTakenOverBetweenStepsAndOldScriptStops() = runTest {
        val firstStep = kotlinx.coroutines.CompletableDeferred<Unit>()
        val nextStep = kotlinx.coroutines.CompletableDeferred<Unit>()
        var continued = false
        val web = com.shlok.ezer.core.tool.ScriptWebPort { bridge ->
            bridge.call("snapshot", kotlinx.serialization.json.JsonObject(emptyMap()))
            firstStep.complete(Unit)
            nextStep.await()
            bridge.call("snapshot", kotlinx.serialization.json.JsonObject(emptyMap()))
            continued = true
            com.shlok.ezer.core.engine.web.ScriptRun.Done(null)
        }
        val control = ManualControl()
        val tools = toolDispatcher(FakeScreen(), web = web).also { it.manualControl = control }
        tools.execute(Part.ToolCall("nav", "web_navigate", """{"url":"https://example.com"}"""))
        val executor = ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {},
            recorder = ActionRecorder(com.shlok.ezer.core.run.record.RunSink.NONE))
        val script = async {
            executor.run(Part.ToolCall("script", com.shlok.ezer.core.testing.WEB_SCRIPT_TOOL, """{"code":"wait"}"""), Origin.Model(1))
        }
        firstStep.await()
        assertTrue(control.begin(timeoutMs = 100))
        control.end()
        nextStep.complete(Unit)
        val result = script.await() as ActionOutcome.Ran
        assertEquals(kotlinx.serialization.json.JsonPrimitive(ManualControl.CHANGED), result.exec.content["error"])
        org.junit.Assert.assertFalse(continued)
        assertTrue(executor.run(Part.ToolCall("fresh", "web_observe", "{}"), Origin.Model(2)) is ActionOutcome.Ran)
    }

    @Test fun everyActionOriginNeedsAFreshScreenAfterManualControl() = runTest {
        for (origin in listOf(Origin.Model(1), Origin.Batch(1), Origin.Script(1), Origin.Replay)) {
            var taps = 0
            val screen = object : ScreenPort by FakeScreen() {
                override suspend fun tapXY(x: Int, y: Int): ActionResult {
                    taps++
                    return ActionResult.Ok(changed = true)
                }
            }
            val control = ManualControl()
            val tools = toolDispatcher(screen).also { it.manualControl = control }
            val recorder = ActionRecorder(object : com.shlok.ezer.core.run.record.RunSink {
                override fun event(e: com.shlok.ezer.core.run.record.RunEvent) = Unit
            })
            val executor = ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {}, recorder = recorder)
            val tap = Part.ToolCall("tap", "phone_tap", """{"x":50,"y":50}""")
            assertTrue(control.begin())
            control.end()
            val refused = executor.run(tap, origin)
            assertTrue("$origin: $refused", refused is ActionOutcome.Refused)
            assertEquals(ManualControl.CHANGED, (refused as ActionOutcome.Refused).code)
            assertEquals(0, taps)
            tools.execute(Part.ToolCall("read", "phone_observe", "{}"))
            assertTrue(executor.run(tap, origin) is ActionOutcome.Ran)
            assertEquals(1, taps)
        }
    }

    @Test fun aHungActionTimesOutForEveryOrigin() = runTest {
        for (origin in listOf(Origin.Model(1), Origin.Batch(1), Origin.Replay, Origin.McpTool(1))) {
            val screen = object : ScreenPort by FakeScreen() {
                override suspend fun tapXY(x: Int, y: Int): ActionResult = kotlinx.coroutines.awaitCancellation()
            }
            val tools = toolDispatcher(screen)
            tools.execute(Part.ToolCall("read", "phone_observe", "{}"))
            val executor = ActionExecutor(tools, OperationGuards(), ConfirmationGate(), gate = {},
                recorder = ActionRecorder(com.shlok.ezer.core.run.record.RunSink.NONE))
            val out = executor.run(Part.ToolCall("tap", "phone_tap", """{"x":50,"y":50}"""), origin)
            assertTrue("$origin: $out", out is ActionOutcome.Ran)
            assertEquals("$origin", kotlinx.serialization.json.JsonPrimitive("action_timeout"), (out as ActionOutcome.Ran).exec.content["error"])
        }
    }

    @Test fun containersAreNotCappedButLeafActionsAre() {
        val tools = toolDispatcher(FakeScreen())
        assertTrue(tools.boundedInside("do_each"))
        assertTrue(tools.boundedInside("phone_run"))
        assertTrue(!tools.boundedInside("phone_tap"))
        assertTrue(com.shlok.ezer.core.general.SpawnAgent.boundedInside)
    }
}
