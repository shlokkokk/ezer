package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.engine.knowledge.ScriptManifest
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.sandbox.CommandResult
import com.shlok.ezer.core.sandbox.PhoneCommandHandler
import com.shlok.ezer.core.tool.OutputClip
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.workspace.SandboxError
import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** `run_command` and `run_bundled_script`. */
internal class CommandRunner(private val session: SandboxSession) {
    private val port = session.port

    suspend fun command(command: String, cwd: String?, timeoutSec: Int, phone: PhoneCommandHandler?): ToolExecution {
        val folder = folder(cwd)
        return session.run { workspace ->
            refuseWhenFull()
            session.news.command(command)
            told(port.runWithPhone(workspace, shell(command), folder, timeoutSec * 1000L, session.news.progress, phone), workspace)
        }
    }

    suspend fun background(command: String, cwd: String?): ToolExecution {
        val folder = folder(cwd)
        return session.run {
            refuseWhenFull()
            session.news.command(command)
            val id = session.jobs.start(command, shell(command), folder)
            ok {
                put("jobId", id); put("status", session.jobs.view(id).state.wire); put("background", true)
                put("hint", "Check it with job_status or job_output (pass the previous nextOffset as offset); stop it with job_stop. It is stopped when the task ends.")
            }
        }
    }

    suspend fun script(source: String, script: String, args: List<String>, timeoutSec: Int, phone: PhoneCommandHandler?): ToolExecution = session.run { workspace ->
        val home = SandboxPaths.normalize(source.trim(), SandboxPaths.SKILLS)?.takeIf { it.startsWith("${SandboxPaths.SKILLS}/") }
            ?: return@run noScript("source must be a directory under ${SandboxPaths.SKILLS}, e.g. skills/documents.")
        val path = SandboxPaths.normalize(script.trim(), home)?.takeIf { it.startsWith("$home/") }
            ?: return@run noScript("script must be a path inside the source directory, e.g. scripts/tool.py.")
        val skill = home.removePrefix("${SandboxPaths.SKILLS}/")
        val file = path.removePrefix("$home/")
        val entry = port.scriptManifest(skill).firstOrNull { it.file == file }
            ?: return@run noScript("$file is not listed as a runnable script of $skill (knowledge_read or skill_read lists its scripts).")
        val interpreter = entry.interpreter ?: ScriptManifest.interpreterFor(file) ?: return@run noScript("only .py, .mjs, .js, .cjs, .sh and .bash scripts can be run.")
        val (runnable, why) = ScriptManifest.effectiveRunnable(entry, port.networkAllowed())
        if (!runnable) return@run noScript("$file is not runnable now: $why.")
        port.prepare()
        if (!exists(workspace, path)) return@run noScript("$file is missing from the source directory.")
        refuseWhenFull()
        if (!port.verifyScript(skill, file)) return@run noScript("$file differs from the copy that comes with Ezer and could not be restored, so it was not run.")
        session.news.script((listOf("$skill/$file") + args).joinToString(" "))
        told(port.runWithPhone(workspace, listOf(interpreter, path) + args, null, timeoutSec * 1000L, session.news.progress, phone), workspace)
    }

    /** A script asks for a tool of the phone by its short name. The call takes the same way as one of the model, with every check and question. */
    fun phone(ctx: ToolContext): PhoneCommandHandler? {
        val sub: SubActions = ctx.sub ?: return null
        val callId = ctx.callId
        val count = AtomicInteger()
        return PhoneCommandHandler { op, args ->
            val name = SHORT_NAMES[op] ?: if (op.startsWith(PHONE)) op else PHONE + op
            if (ctx.tools[name]?.sandboxCallable != true) buildJsonObject {
                put("ok", false); put("error", "unknown_phone_command"); put("message", "There is no phone command $op for scripts.")
            } else sub.run(Part.ToolCall("$callId.phone${count.incrementAndGet()}", name, args.toString())).content
        }
    }

    private fun shell(command: String) = listOf("/bin/sh", "-lc", command)

    private fun folder(cwd: String?): String? {
        val asked = cwd?.trim()?.ifEmpty { null } ?: return null
        val clean = SandboxPaths.normalize(asked)?.takeIf(SandboxPaths::isWritable) ?: throw FilePlaces.outside()
        return clean.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
    }

    private fun noScript(why: String) = fail("script_unavailable", why, recoverable = false)

    private suspend fun exists(workspace: String, path: String): Boolean = withContext(Dispatchers.IO) {
        val (root, rel) = port.hostRoot(workspace, path, false) ?: return@withContext false
        try {
            port.files.openRead(root, rel).close()
            true
        } catch (_: SandboxError) {
            false
        } catch (_: IOException) {
            false
        }
    }

    private fun refuseWhenFull() {
        if (port.freeBytes() < KEEP_FREE) {
            throw SandboxError("storage_low", "The phone has less than 500 MB free, so sandbox commands are refused. Tell the user to free up space.", recoverable = false)
        }
    }

    private suspend fun told(result: CommandResult, workspace: String): ToolExecution {
        val (shown, clipped) = OutputClip.clip(result.output)
        val saved = if (clipped) save(workspace, result.output) else null
        val hints = listOfNotNull(
            "The output was clipped to its head and tail. The full output is in fullOutputPath; read it with read_file (offset/limit).".takeIf { saved != null },
            "The output was clipped to its head and tail, and the full output could not be saved. Write it to a file yourself if you need the rest.".takeIf { clipped && saved == null },
            "The command hit its time limit and was stopped. Use a larger timeoutSec (up to 600) or do less per command.".takeIf { result.timedOut },
            ("Killed by the system (out of memory): the system killed the command, most likely for lack of memory. " +
                "Use a lighter approach (smaller inputs, process in parts).").takeIf { result.killedBySystem },
            "Only the first 1 MB of output was kept. Write large output to a file instead of printing it.".takeIf { result.droppedBytes > 0 },
            withContext(Dispatchers.IO) { session.sizeHint(workspace) },
        )
        return ToolExecution(buildJsonObject {
            put("ok", result.exitCode == 0 && !result.timedOut)
            put("exitCode", result.exitCode); put("timedOut", result.timedOut); put("killedBySystem", result.killedBySystem); put("durationMs", result.durationMs)
            put("output", shown); put("outputTruncated", clipped || result.droppedBytes > 0)
            if (saved != null) put("fullOutputPath", saved)
            if (result.droppedBytes > 0) put("droppedBytes", result.droppedBytes)
            put("network", if (result.network) "on" else "off")
            if (hints.isNotEmpty()) put("hint", hints.joinToString(" "))
        })
    }

    /** The command is done and may have changed things. That its output finds no place must not hide that. */
    private suspend fun save(workspace: String, text: String): String? = withContext(Dispatchers.IO) {
        try {
            port.tree.shared { port.saveOutput(workspace, text) }
        } catch (_: IOException) {
            null
        } catch (_: SandboxError) {
            null
        }
    }

    private companion object {
        const val KEEP_FREE = 500L shl 20
        const val PHONE = "phone_"
        val SHORT_NAMES = mapOf("type" to "phone_type_text", "clear" to "phone_clear_text", "key" to "phone_press_key", "launch" to "phone_launch_app", "dump" to "phone_list_elements")
    }
}

internal fun JsonObject.isDone(): Boolean = this["ok"] == JsonPrimitive(true)
