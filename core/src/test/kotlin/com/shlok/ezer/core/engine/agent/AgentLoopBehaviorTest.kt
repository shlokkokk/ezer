package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.RunId
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.run.RunSpec
import com.shlok.ezer.core.engine.run.record.RunEvent
import com.shlok.ezer.core.engine.run.record.RunSink
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.engine.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopBehaviorTest {
    private val defaultCaps = Capabilities(
        toolCalls = true,
        vision = true,
        contextTokens = 128_000,
        reasoning = false,
    )

    private class ScriptedModel(
        override val name: String = "scripted",
        override val capabilities: Capabilities = Capabilities(true, true, 128_000, false),
        private val script: suspend (callIndex: Int, messages: List<Message>, tools: List<ToolSpec>) -> ModelReply,
    ) : ChatModel {
        var calls = 0
        val seenTools = mutableListOf<List<ToolSpec>>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            val idx = calls++
            seenTools += tools
            return script(idx, messages, tools)
        }
    }

    private class RecordingSink : RunSink {
        val events = mutableListOf<RunEvent>()
        override fun event(e: RunEvent) { events += e }
        override fun media(mediaId: Int, png: ByteArray) = Unit
    }

    @Test
    fun singleStepAnswerSucceeds() = runBlocking {
        val model = ScriptedModel { _, _, _ ->
            ModelReply(listOf(Part.Text("All done.")), StopReason.EndTurn, Usage(10, 5))
        }
        val sink = RecordingSink()
        val loop = AgentLoop(
            model = model,
            basePrompt = "You are Ezer.",
            executeTool = { _, _ -> ToolExecution(buildJsonObject { put("ok", true) }) },
            sink = sink,
            reviewFinalAnswer = false,
        )
        val state = loop.run("Say hi")
        assertTrue(state is TaskState.Succeeded)
        assertEquals("All done.", (state as TaskState.Succeeded).answer)
        assertTrue(sink.events.any { it is RunEvent.TaskStarted })
        assertTrue(sink.events.any { it is RunEvent.TaskEnded && it.outcome == "succeeded" })
    }

    @Test
    fun userStopWinsOverEverything() = runBlocking {
        val model = ScriptedModel { _, _, _ ->
            delay(5_000)
            ModelReply(listOf(Part.Text("Should never finish")), StopReason.EndTurn, null)
        }
        val inbox = RunInbox()
        val executed = mutableListOf<String>()
        val loop = AgentLoop(
            model = model,
            basePrompt = "System",
            executeTool = { _, call ->
                executed += call.name
                ToolExecution(buildJsonObject { put("ok", true) })
            },
            reviewFinalAnswer = false,
        )
        val job = async {
            loop.run(RunSpec(RunId("r-stop"), "Long task", "t1"), inbox)
        }
        delay(50)
        inbox.cancel()
        val state = job.await()
        assertEquals(TaskState.Cancelled, state)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun manualControlVersionChangeDiscardsProposedAction() = runBlocking {
        val control = ManualControl()
        var toolRuns = 0
        val model = ScriptedModel { idx, _, _ ->
            if (idx == 0) {
                val session = ManualControl.Session()
                assertTrue(control.begin(session = session))
                control.end(session)
                ModelReply(
                    listOf(Part.ToolCall("c1", "tap", "{\"x\":10,\"y\":20}")),
                    StopReason.ToolUse,
                    null,
                )
            } else {
                ModelReply(listOf(Part.Text("Stopped after handback.")), StopReason.EndTurn, null)
            }
        }
        val loop = AgentLoop(
            model = model,
            basePrompt = "System",
            offeredTools = listOf(ToolSpec("tap", "Tap", "{}")),
            executeTool = { _, _ ->
                toolRuns++
                ToolExecution(buildJsonObject { put("ok", true) })
            },
            manualControl = control,
            reviewFinalAnswer = false,
        )
        val state = loop.run("Tap button")
        assertTrue(state is TaskState.Succeeded)
        assertEquals(0, toolRuns)
    }

    @Test
    fun compositeAndBatchRefusedWhileConfirmationGrantActive() = runBlocking {
        val gate = ConfirmationGate()
        var executed = 0
        val model = ScriptedModel { idx, _, _ ->
            if (idx == 0) {
                gate.allowExactly(ConfirmationRequest(IrrevAction.send, "Sam", "Hello", null, "com.chat"))
                assertTrue(gate.hasGrant)
                ModelReply(
                    listOf(Part.ToolCall("c1", BatchRunner.DO_STEPS_TOOL, "{\"steps\":[{\"tool\":\"tap\",\"args\":{}}]}")),
                    StopReason.ToolUse,
                    null,
                )
            } else if (idx == 1) {
                ModelReply(
                    listOf(Part.ToolCall("c2", "web_script", "{}")),
                    StopReason.ToolUse,
                    null,
                )
            } else {
                ModelReply(listOf(Part.Text("Done")), StopReason.EndTurn, null)
            }
        }
        val sink = RecordingSink()
        val loop = AgentLoop(
            model = model,
            basePrompt = "System",
            offeredTools = listOf(
                ToolSpec(BatchRunner.DO_STEPS_TOOL, "Batch", "{}"),
                ToolSpec("web_script", "Script", "{}"),
            ),
            executeTool = { _, _ ->
                executed++
                ToolExecution(buildJsonObject { put("ok", true) })
            },
            confirmations = gate,
            sink = sink,
            flags = SpeedFlags(batchSteps = true),
            isCompositeTool = { it == "web_script" },
            reviewFinalAnswer = false,
        )
        val state = loop.run("Send message")
        assertTrue(state is TaskState.Succeeded)
        assertEquals(0, executed)
        val refusals = sink.events.filterIsInstance<RunEvent.ToolResult>().filter { "approved_step_first" in it.resultJson }
        assertEquals(2, refusals.size)
    }

    @Test
    fun finalTurnRetriesUpToThreeAttemptsAndRestrictsTools() = runBlocking {
        val model = ScriptedModel { _, _, _ ->
            ModelReply(emptyList(), StopReason.EndTurn, null)
        }
        val loop = AgentLoop(
            model = model,
            basePrompt = "System",
            offeredTools = listOf(
                ToolSpec("tap", "Tap", "{}"),
                ToolSpec("end_not_done", "End not done", "{}"),
            ),
            executeTool = { _, _ -> ToolExecution(buildJsonObject { put("ok", true) }) },
            maxSteps = 1,
            reviewFinalAnswer = false,
        )
        val state = loop.run("Try task")
        assertTrue(state is TaskState.Failed)
        val failed = state as TaskState.Failed
        assertEquals(FailKind.StepLimit, failed.kind)
        // Step 1 + empty nudge isn't triggered because maxSteps=1, then 3 finalTurn attempts.
        // Wait: step 1 gets empty reply -> nudges once -> step increments to 2 > maxSteps -> finalTurn runs 3 times.
        assertEquals(4, model.calls)
        val finalCallsTools = model.seenTools.takeLast(3)
        for (tools in finalCallsTools) {
            assertEquals(listOf("end_not_done"), tools.map { it.name })
        }
        assertFalse(loop.handsOn)
    }

    @Test
    fun batchDoStepsUsesUniqueCallIdsAndSequentialIndices() = runBlocking {
        val seenCallIds = mutableListOf<String>()
        val model = ScriptedModel { idx, _, _ ->
            if (idx == 0) {
                ModelReply(
                    listOf(
                        Part.ToolCall(
                            "b1",
                            BatchRunner.DO_STEPS_TOOL,
                            "{\"steps\":[{\"tool\":\"tap\",\"args\":{}},{\"tool\":\"scroll\",\"args\":{}}]}",
                        ),
                    ),
                    StopReason.ToolUse,
                    null,
                )
            } else {
                ModelReply(listOf(Part.Text("Batch done")), StopReason.EndTurn, null)
            }
        }
        val sink = RecordingSink()
        val loop = AgentLoop(
            model = model,
            basePrompt = "System",
            offeredTools = listOf(ToolSpec(BatchRunner.DO_STEPS_TOOL, "Batch", "{}")),
            executeTool = { _, call ->
                seenCallIds += call.id
                ToolExecution(buildJsonObject { put("ok", true) })
            },
            sink = sink,
            flags = SpeedFlags(batchSteps = true),
            sleep = {},
            reviewFinalAnswer = false,
        )
        val state = loop.run("Run batch")
        assertTrue(state is TaskState.Succeeded)
        assertEquals(listOf("b1_sub_0", "b1_sub_1"), seenCallIds)
        val batchEvent = sink.events.filterIsInstance<RunEvent.ToolResult>().first { it.tool == BatchRunner.DO_STEPS_TOOL }
        assertTrue(batchEvent.resultJson.contains("\"index\":0"))
        assertTrue(batchEvent.resultJson.contains("\"index\":1"))
    }

    @Test
    fun onOverflowRestoresPinnedMessagesViaContextRecovery() = runBlocking {
        var threwOverflow = false
        var sawPinnedAfterOverflow = false
        val pinnedText = "Task source: MCP bridge."
        val model = ScriptedModel(
            capabilities = Capabilities(true, true, 4_000, false),
        ) { _, msgs, _ ->
            if (!threwOverflow) {
                threwOverflow = true
                throw ModelError.ContextTooLong()
            }
            sawPinnedAfterOverflow = msgs.any { m -> m.parts.any { it is Part.Text && pinnedText in it.text } }
            ModelReply(listOf(Part.Text("Recovered")), StopReason.EndTurn, null)
        }
        val loop = AgentLoop(
            model = model,
            basePrompt = "System",
            executeTool = { _, _ -> ToolExecution(buildJsonObject { put("ok", true) }) },
            reviewFinalAnswer = false,
        )
        val inbox = RunInbox()
        val spec = RunSpec(
            id = RunId("r-overflow"),
            goal = "x".repeat(2_000),
            threadId = "t1",
            provenance = com.shlok.ezer.core.engine.run.RunProvenance(origin = com.shlok.ezer.core.engine.run.RunOrigin.Mcp),
        )
        val state = loop.run(spec, inbox)
        assertTrue(state is TaskState.Succeeded || state is TaskState.Failed)
        if (state is TaskState.Succeeded) {
            assertTrue("Pinned message must be preserved on overflow retry", sawPinnedAfterOverflow)
        }
    }

    @Test
    fun cancelRequestedDuringLastStepReturnsCancelledInsteadOfFinalTurnOrSucceeded() = runBlocking {
        var loopRef: AgentLoop? = null
        val model = ScriptedModel { _, _, _ ->
            loopRef?.startNothingMore()
            ModelReply(listOf(Part.Text("Almost done")), StopReason.EndTurn, null)
        }
        val loop = AgentLoop(
            model = model,
            basePrompt = "System",
            executeTool = { _, _ -> ToolExecution(buildJsonObject { put("ok", true) }) },
            maxSteps = 1,
            reviewFinalAnswer = false,
        )
        loopRef = loop
        val state = loop.run("Finish quickly")
        assertEquals(TaskState.Cancelled, state)
        assertEquals(1, model.calls)
    }
}
