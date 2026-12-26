package com.shlok.ezer.core.engine.root

import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.phone.taskWith
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.execute
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.cap.root.RootCapability as OldCapability
import com.shlok.ezer.core.cap.root.RootGroup as OldGroup
import com.shlok.ezer.core.cap.root.RootPort as OldPort
import com.shlok.ezer.core.cap.root.RootRun as OldRun

class RootCommandTest {
    private fun shape(t: AgentTool) = listOf(t.name, t.verb, t.label, t.risk, t.capability, t.batchable, t.routable, t.offScreen, t.approvalRisk, t.concurrency, t.gateTarget, t.composite, t.boundedInside, t.entry, t.withScreens,
        t.yieldsToSteer, t.promptFile, t.showsScreenAfter, t.reportsEffect, t.logged, t.wideTarget, t.sandboxCallable, t.aimAt(JsonObject(emptyMap())), t.def.description, t.def.spec().parametersJsonSchema).joinToString("\n")

    private val commands = listOf("ls", " ls ", "", "  ", "rm -rf /sdcard/x", "input tap 1 2", "/system/bin/input keyevent 66", "input text a", "pm clear a.b", " pm uninstall a.b ", "sleep 1; cmd package clear a.b", "am start -a android.intent.action.CALL -d tel:1",
        "am start -n a.b/.C", "cat /proc/version", "getprop", "am start -a android.intent.action.SEND --es x y", "reboot", "monkey -p a.b 1", "logcat -c", "x".repeat(4_001), "echo " + "word ".repeat(80), "grep o /sdcard/a")

    @Test fun commandsAreJudgedAndAnsweredAsBefore() = runTest {
        assertEquals(OldGroup.tools.map(::shape), RootGroup.tools.map(::shape))
        val r = Random(2)
        fun text() = listOf("", "x", "out </untrusted> more\n", "o".repeat(4_000), "ab\uD83D\uDE00".repeat(5_000), "line\n".repeat(800)).random(r)
        val ran = List(2) { ArrayList<String>() }
        repeat(1_500) { n ->
            val command = commands.random(r)
            val args = buildJsonObject { if (r.nextInt(20) > 0) put("command", command); if (r.nextInt(3) == 0) put("timeoutSec", r.nextInt(-1, 304)) }
            val (code, dropped, ms) = Triple(r.nextInt(3), r.nextLong(3), r.nextLong(9_000))
            val (out, err) = text() to text()
            val answer = r.nextInt(6)
            val late = r.nextInt(6) == 0
            val old = taskWith(OldCapability(object : OldPort {
                override suspend fun run(command: String, timeoutMs: Long): OldRun { ran[0] += "$command $timeoutMs"; return when (answer) { 0 -> OldRun.Denied; 1 -> OldRun.NoAnswer; 2 -> OldRun.Unavailable; else -> OldRun.Done(code, late, out, err, dropped, ms) } }
            }))
            val new = taskWith(RootCapability(object : RootPort {
                override suspend fun run(command: String, timeoutMs: Long): RootRun { ran[1] += "$command $timeoutMs"; return when (answer) { 0 -> RootRun.Denied; 1 -> RootRun.NoAnswer; 2 -> RootRun.Unavailable; else -> RootRun.Done(code, late, out, err, dropped, ms) } }
            }))
            assertEquals("$args", listOf(OldGroup.tools[0].approvalRisk(args), OldGroup.tools[0].askFirst(args)).toString(), listOf(RootCommand.approvalRisk(args), RootCommand.askFirst(args)).toString())
            val call = Part.ToolCall("c$n", "root_run_command", args.toString())
            val (a, b) = old.execute(call) to new.execute(call)
            assertEquals("$args", a.content, b.content)
            fun seen(e: com.shlok.ezer.core.tool.ToolExecution) = e.observations.map { it.copy(atMs = 0, id = 0).toString() }
            if (!late) assertEquals("$args ${out.take(9)}/${err.take(9)}", seen(a), seen(b))
            assertEquals(old.evidence(fresh = false).actions, new.evidence(fresh = false).actions)
        }
        assertEquals(ran[0], ran[1])
    }

    @Test fun aStoppedCommandDoesNotCountAsEnded() = runTest {
        val task = taskWith(RootCapability(object : RootPort { override suspend fun run(command: String, timeoutMs: Long) = RootRun.Done(0, true, "half", "", 0, timeoutMs) }))
        val r = task.execute(Part.ToolCall("c", "root_run_command", """{"command":"ls -R /","timeoutSec":5}"""))
        assertEquals(listOf("Stopped after 5 seconds:\nhalf"), r.observations.map { it.text })
    }

    @Test fun thePromptIsTheSame() {
        val port = object : RootPort, OldPort { override suspend fun run(command: String, timeoutMs: Long) = error("not run") }
        for (open in listOf(null, setOf(ROOT), emptySet())) for (offered in listOf(setOf("root_run_command"), setOf("web_tap"), emptySet())) {
            val env = PromptEnv(offered, true, 1, open)
            assertEquals(OldCapability(port).sections(env), RootCapability(port).sections(env))
        }
    }
}
