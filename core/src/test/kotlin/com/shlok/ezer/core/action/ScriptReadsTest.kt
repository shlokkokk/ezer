package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionOutcome
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.engine.web.SCRIPT_MAX_READS
import com.shlok.ezer.core.engine.web.ScriptRun
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.testing.WEB_SCRIPT_TOOL
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ScriptWebPort
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptReadsTest {
    @Test fun pollingAnUnchangedPageNeitherStopsTheTaskNorLeaks() = runTest {
        val web = FakeWebPort().apply { elements = listOf(UiElement("@e1", "button", "Search", 540, 120, listOf(0, 0, 999, 100), "#go", true, false, false)) }
        val port = ScriptWebPort(web) { b ->
            repeat(SCRIPT_MAX_READS) { b.call("snapshot", JsonObject(emptyMap())) }
            ScriptRun.Done("\"done\"")
        }
        val tools = toolDispatcher(FakeScreen(), web = port)
        tools.execute(Part.ToolCall("n", "web_navigate", """{"url":"https://shop.example.com/"}"""))
        val guards = OperationGuards()
        val executor = ActionExecutor(tools, guards, ConfirmationGate(), gate = {}, recorder = ActionRecorder(RunSink.NONE))

        val script = executor.run(Part.ToolCall("s", WEB_SCRIPT_TOOL, """{"code":"poll"}"""), Origin.Model(1))
        assertTrue("$script", script is ActionOutcome.Ran)
        assertNull(guards.stop)
        val reads = (script as ActionOutcome.Ran).after.filter { it.code == GuardCode.ReadLoop }
        assertTrue("Re-reads inside a script should warn", reads.isNotEmpty())
        assertTrue(script.verdicts.all { it.severity == com.shlok.ezer.core.safety.guard.Severity.Warn })

        val later = (2..5).map { executor.run(Part.ToolCall("m$it", "phone_list_elements", "{}"), Origin.Model(it)) as ActionOutcome.Ran }
        assertEquals(emptyList<String>(), later.flatMap { o -> o.verdicts.map { it.code.wire } }.filter { it == "read_loop" })
        assertNull(guards.stop)
    }
}
