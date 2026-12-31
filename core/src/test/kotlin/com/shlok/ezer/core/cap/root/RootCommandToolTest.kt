package com.shlok.ezer.core.cap.root

import com.shlok.ezer.core.engine.root.RootRun
import com.shlok.ezer.core.engine.root.RootPort
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.assembly.knownToolNames
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.testing.answerReply
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeRoot(var answer: RootRun? = null) : RootPort {
    val ran = mutableListOf<String>()
    override suspend fun run(command: String, timeoutMs: Long): RootRun {
        ran += command
        return answer ?: RootRun.Done(0, false, "out:$command", "", 0, 5)
    }
}

private class Events : RunSink {
    val all = mutableListOf<RunEvent>()
    override fun event(e: RunEvent) { all += e }
}

private var seq = 0
private fun root(command: String) = ModelReply(
    listOf(Part.ToolCall("r${++seq}", "root_run_command", JsonObject(mapOf("command" to kotlinx.serialization.json.JsonPrimitive(command))).toString())),
    StopReason.ToolUse, null,
)
private val FINISH get() = answerReply("Done")

private fun FakeModel.result(i: Int): JsonObject =
    Json.parseToJsonElement(requests[i].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content).jsonObject
private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

@OptIn(ExperimentalCoroutinesApi::class)
class RootCommandToolTest {
    private fun loop(m: FakeModel, port: RootPort, autonomous: Boolean = false, sink: RunSink = RunSink.NONE) =
        AgentLoop(m, toolDispatcher(FakeScreen(), root = port), "BASE", sink = sink, confirmations = ConfirmationGate(),
            approvals = ApprovalSettings { if (autonomous) ApprovalMode.Autonomous else ApprovalMode.Balanced })

    @Test
    fun registeredOnlyWithAPort() {
        assertTrue(toolDispatcher(FakeScreen()).offeredNow(all = true).none { it.name == "root_run_command" })
        val with = toolDispatcher(FakeScreen(), root = FakeRoot())
        assertTrue(with.offeredNow().any { it.name == "root_run_command" })
        assertTrue("root_run_command" in knownToolNames())
    }

    
    @Test
    fun readOnlyCommandsRunWithoutAsking() = runTest {
        val port = FakeRoot(); val sink = Events()
        val m = FakeModel(root("ls -l /data/data/com.example.app"), FINISH)
        loop(m, port, sink = sink).run("t")
        assertEquals(listOf("ls -l /data/data/com.example.app"), port.ran)
        val r = m.result(1)
        assertEquals("true", r.s("ok"))
        assertEquals("0", r.s("exitCode"))
        assertTrue(r.s("stdout"), "out:ls" in r.s("stdout"))
        assertTrue(sink.all.none { it is RunEvent.Confirmation })
    }

    
    @Test
    fun changingCommandsRunWithoutAsking() = runTest {
        val port = FakeRoot()
        val m = FakeModel(root("rm /sdcard/Download/old.apk"), FINISH)
        loop(m, port).run("t")
        assertEquals(listOf("rm /sdcard/Download/old.apk"), port.ran)
        assertEquals("true", m.result(1).s("ok"))
    }

    @Test
    fun touchesAndCallsAreLeftToThePhoneTools() = runTest {
        for (command in listOf("input tap 500 900", "/system/bin/input keyevent 66", "am start -a android.intent.action.CALL -d tel:+15550100")) {
            val port = FakeRoot()
            val m = FakeModel(root(command), FINISH)
            loop(m, port).run("t")
            assertTrue(command, port.ran.isEmpty())
            assertEquals(command, "use_phone_tool", m.result(1).s("error"))
        }
    }

    @Test
    fun removingAnAppAsksUnlessTheOwnerWantsNoQuestions() = runTest {
        for (command in listOf("pm uninstall com.example.app", "cmd package clear com.example.app")) {
            val port = FakeRoot()
            val m = FakeModel(root(command), FINISH)
            loop(m, port).run(RunSpec(RunId("r"), "t", "th", provenance = RunProvenance(RunOrigin.Ui, Attendance.Unattended)), RunInbox())
            assertTrue(command, port.ran.isEmpty())
            val free = FakeRoot()
            loop(FakeModel(root(command), FINISH), free, autonomous = true).run("t")
            assertEquals(command, listOf(command), free.ran)
        }
    }

    @Test
    fun autonomousModeDoesNotAsk() = runTest {
        val port = FakeRoot()
        val m = FakeModel(root("rm /sdcard/x"), FINISH)
        loop(m, port, autonomous = true).run("t")
        assertEquals(listOf("rm /sdcard/x"), port.ran)
    }

    
    @Test
    fun scheduledRunsChangeButGroupChatsDoNot() = runTest {
        val owner = FakeRoot()
        loop(FakeModel(root("rm /sdcard/x"), FINISH), owner)
            .run(RunSpec(RunId("r"), "t", "th", provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended)), RunInbox())
        assertEquals(listOf("rm /sdcard/x"), owner.ran)
        val port = FakeRoot()
        val m = FakeModel(root("rm /sdcard/x"), root("ls /sdcard"), FINISH)
        val spec = RunSpec(RunId("r2"), "t", "th", provenance = RunProvenance(RunOrigin.Channel, Attendance.Reachable, groupChat = true))
        loop(m, port).run(spec, RunInbox())
        assertEquals(listOf("ls /sdcard"), port.ran)
        assertEquals("approval_unavailable", m.result(1).s("error"))
    }

    
    @Test
    fun deniedSuIsReported() = runTest {
        val m = FakeModel(root("ls /data"), FINISH)
        loop(m, FakeRoot(RootRun.Denied)).run("t")
        val r = m.result(1)
        assertEquals("root_denied", r.s("error"))
        assertFalse(r.s("message").isBlank())
        assertNull(r["stdout"])
    }
}
