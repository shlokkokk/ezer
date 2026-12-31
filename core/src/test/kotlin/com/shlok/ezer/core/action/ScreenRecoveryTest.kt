package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionOutcome
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenRecoveryTest {
    @Test fun lockedMidRunDoesNotExecutePendingTap() = runTest {
        val content = tapBlockedBy(ScreenRecoveryRequired())
        assertEquals(JsonPrimitive("screen_changed_during_lock"), content["error"])
    }

    @Test fun targetRestoreFailureLeavesPendingTapUnexecuted() = runTest {
        val content = tapBlockedBy(TargetAppRestoreFailed("com.chat", "Could not reopen com.chat."))
        assertEquals(JsonPrimitive("target_app_restore_failed"), content["error"])
        assertEquals(JsonPrimitive("com.chat"), content["package"])
        assertEquals(JsonPrimitive(true), content["recoverable"])
        assertEquals(JsonPrimitive(false), content["counts_as_failure"])
    }

    private suspend fun tapBlockedBy(failure: Exception): JsonObject {
        var taps = 0
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun tapXY(x: Int, y: Int): ActionResult {
                taps++
                return ActionResult.Ok(changed = true)
            }
        }
        val tools = toolDispatcher(screen)
        val executor = ActionExecutor(tools, OperationGuards(), ConfirmationGate(),
            gate = { throw failure }, recorder = ActionRecorder(RunSink.NONE))
        val result = executor.run(Part.ToolCall("tap", "phone_tap", """{"x":10,"y":20}"""), Origin.Model(1))
        assertTrue(result is ActionOutcome.Ran)
        val content = (result as ActionOutcome.Ran).content
        assertEquals(JsonPrimitive(false), content["executed"])
        assertEquals(0, taps)
        return content
    }
}
