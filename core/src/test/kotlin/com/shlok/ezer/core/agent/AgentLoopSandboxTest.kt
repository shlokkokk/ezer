package com.shlok.ezer.core.agent

import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.sandbox.CommandResult
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private var n = 0
private fun call(name: String, args: JsonObject) = Part.ToolCall("s${++n}", name, args.toString())
private fun tools(c: Part.ToolCall) = ModelReply(listOf(c), StopReason.ToolUse, null)
private fun cmd(command: String) = tools(call("run_command", buildJsonObject { put("command", command) }))
private fun finish() = com.shlok.ezer.core.testing.answerReply("Calculated")
private fun toolResults(m: FakeModel): List<JsonObject> = m.requests.last().filter { it.role == Role.Tool }
    .flatMap { it.parts.filterIsInstance<Part.ToolResult>() }.map { Json.parseToJsonElement(it.content).jsonObject }

class AgentLoopSandboxTest {
    private val sb = FakeSandbox()
    private fun loop(model: FakeModel, gate: suspend ((TaskState?) -> Unit) -> Unit = {}) =
        AgentLoop(model, toolDispatcher(FakeScreen(), sandbox = sb), "BASE", gate = gate)

    @Test fun sandboxToolsSkipGate() = runTest {
        var gated = 0
        sb.next = { CommandResult(1, false, false, 10, "err", 0, false) }
        val m = FakeModel(*(1..6).map { cmd("false $it") }.toTypedArray(),
            tools(call("write_file", buildJsonObject { put("path", "a.txt"); put("content", "1") })), finish())
        val r = loop(m) { gated++ }.run("Calculate it")
        assertTrue(r.toString(), r is TaskState.Succeeded)
        assertEquals(0, gated)
        assertEquals(6, sb.runs.size)
        assertTrue(toolResults(m).none { it.containsKey("guard") })
    }

    @Test fun fiveIdenticalFailuresStop() = runTest {
        sb.next = { CommandResult(2, false, false, 10, "No such file", 0, false) }
        val m = FakeModel(cmd("python3 x.py"), repeatLast = true)
        val r = loop(m).run("Run the script")
        assertTrue(r.toString(), r is TaskState.Failed)
        r as TaskState.Failed
        assertTrue(r.reason, r.reason.startsWith("Safely stopped (sandbox_loop)"))
        assertEquals(FailKind.Guard, r.kind)
        assertEquals(5, sb.runs.size)
        val results = toolResults(m)
        assertTrue(results[1].containsKey("guard").not())
        val guard = results[2]["guard"]!!.jsonArray.single().jsonObject
        assertEquals("sandbox_loop", guard["code"]!!.jsonPrimitive.content)
        assertEquals("warn", guard["severity"]!!.jsonPrimitive.content)
    }

    @Test fun budgetExhausted() = runTest {
        sb.next = { CommandResult(0, false, false, 20 * 60_000L, "ok", 0, false) }
        val m = FakeModel(cmd("a"), cmd("b"), cmd("c"), finish())
        val r = loop(m).run("Long task")
        assertTrue(r is TaskState.Succeeded)
        assertEquals(2, sb.runs.size)
        val last = toolResults(m).last()
        assertEquals("sandbox_budget_exhausted", last["error"]!!.jsonPrimitive.content)
    }

    @Test fun timeoutCappedToRemainingBudget() = runTest {
        sb.next = { CommandResult(0, false, false, 25 * 60_000L, "ok", 0, false) }
        val m = FakeModel(cmd("a"), tools(call("run_command", buildJsonObject { put("command", "b"); put("timeoutSec", 600) })), cmd("c"), finish())
        loop(m).run("Long task")
        assertEquals(60_000L, sb.runs[0].timeoutMs)
        assertEquals(300_000L, sb.runs[1].timeoutMs)
        assertEquals(2, sb.runs.size)
    }

    @Test fun endNotDoneAfterASuccessfulCommandEndsAtOnce() = runTest {
        sb.next = { CommandResult(0, false, false, 10, "<html>404</html>", 0, false) }
        val m = FakeModel(cmd("curl -s https://example.com/price"),
            tools(call("end_not_done", buildJsonObject { put("message", "The page will not open, cannot read the price") })))
        val r = loop(m).run("Check the current price")
        assertTrue(r.toString(), r is TaskState.Failed)
        assertTrue((r as TaskState.Failed).reason, "The page will not open, cannot read the price" in r.reason)
        assertEquals(2, m.requests.size)
    }

    @Test fun commandsMakingProgressKeepRepeatedCollectionFromClosingOut() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        sb.next = { CommandResult(0, false, false, 10, "Tests ${sb.runs.size} passed", 0, false) }
        val m = FakeModel(
            tools(call("phone_observe", buildJsonObject { })),
            tools(call("phone_observe", buildJsonObject { })),
            cmd("python3 audit.py --test 1"),
            tools(call("phone_observe", buildJsonObject { })),
            cmd("python3 audit.py --test 2"),
            tools(call("phone_observe", buildJsonObject { })),
            finish(),
        )
        val end = AgentLoop(m, toolDispatcher(FakeScreen(), sandbox = sb), "BASE", sink = sink).run("Do the audit")
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals(2, sb.runs.size)
        assertTrue(events.none { it is RunEvent.State && it.name == "no_new_data" })
    }
}
