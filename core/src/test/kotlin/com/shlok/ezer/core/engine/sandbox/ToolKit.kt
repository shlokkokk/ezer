package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.sandbox.CommandResult
import com.shlok.ezer.core.sandbox.FolderFiles
import com.shlok.ezer.core.sandbox.PhoneCommandHandler
import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.sandbox.SandboxProcess
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.ToolInfo
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.invalid
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.workspace.SandboxError
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Granted folders in memory, with the rule about hashes. */
internal class MemoryFolders : FolderFiles {
    val files = HashMap<String, ByteArray>()
    override fun read(path: String) = files[path] ?: throw SandboxError("file_not_found", "$path does not exist.", true)
    override fun write(path: String, content: ByteArray, expectedHash: String?, append: Boolean): ByteArray {
        val now = files[path]
        if (now != null && expectedHash != FolderFiles.hash(now)) throw SandboxError("file_changed", "$path changed.", true)
        return ((if (append && now != null) now else ByteArray(0)) + content).also { files[path] = it }
    }
}

/** A process that said everything at once and ends when it is told to. */
internal class SaidProcess(text: String, over: Boolean) : SandboxProcess {
    private val end = CountDownLatch(if (over) 0 else 1)
    override val stdin: OutputStream = ByteArrayOutputStream()
    override val stdout: InputStream = ByteArrayInputStream(text.toByteArray())
    override val stderr: InputStream = ByteArrayInputStream(ByteArray(0))
    override fun awaitExit(timeoutMs: Long): Int? = if (end.await(timeoutMs, TimeUnit.MILLISECONDS)) 3 else null
    override fun close() = end.countDown()
}

internal class TestBox(val fake: FakeSandbox = FakeSandbox(), override val folderFiles: MemoryFolders = MemoryFolders()) : SandboxPort by fake {
    val processes = ArrayList<SaidProcess>()
    val opened = ArrayList<String>()
    var jobEnds = true
    val dir = fake.workspaceDir("c")

    override suspend fun openProcess(workspace: String, argv: List<String>, cwd: String?, environment: Map<String, String>, maxSeconds: Int): SandboxProcess {
        opened += "$workspace $argv $cwd $environment $maxSeconds"
        return SaidProcess("hello\nworld", jobEnds).also { processes += it }
    }

    override suspend fun runWithPhone(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long, onProgress: (String) -> Unit, phone: PhoneCommandHandler?): CommandResult {
        onProgress("working")
        return fake.runWithPhone(workspace, argv, cwd, timeoutMs, onProgress, phone)
    }
}

private class PhoneTool(override val name: String, override val sandboxCallable: Boolean) : ToolInfo {
    override val verb = Verb.Tap
    override val capability = "phone"
    override val batchable = false
    override val routable = false
    override val label: String? = null
}

/** One task with the tools of [capability], called as the task would call them. */
internal class TestTask(val capability: Capability, vision: VisionService? = null, sees: Boolean = false) {
    val ctx = ToolContext(
        ToolConfig(sees, null, false, vision, false, false, null, null, null, null, null), EvidenceLog(),
        ToolIndex(listOf("phone_tap", "phone_type_text", "phone_clear_text", "phone_press_key", "phone_launch_app", "phone_list_elements").map { PhoneTool(it, true) } + PhoneTool("phone_screenshot", false)), null, Shots(),
    )
    val phoneCalls = ArrayList<String>()

    init {
        capability.onTaskStart(ctx)
        ctx.callId = "call7"
        ctx.sub = SubActions { call -> phoneCalls += "${call.id} ${call.name} ${call.argsJson}"; ok { put("did", call.name) } }
    }

    fun tool(name: String): AgentTool = capability.tools().first { it.name == name }

    suspend fun run(name: String, args: JsonObject): ToolExecution = try { tool(name).execute(Args(tool(name).def, args), ctx) } catch (e: ArgError) { invalid(e) }
    suspend fun run(name: String, args: String): ToolExecution = run(name, Json.parseToJsonElement(args).jsonObject)
    fun offered() = capability.tools().filter { it.available(ctx) && it.offered(ctx) }.map { it.name }
}
