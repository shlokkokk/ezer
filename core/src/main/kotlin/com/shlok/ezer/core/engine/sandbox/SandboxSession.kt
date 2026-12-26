package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.sandbox.FolderFiles
import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.workspace.SandboxError
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the screen of the task is told while the sandbox works. */
internal class SandboxNews(
    val command: (String) -> Unit = {}, val progress: (String) -> Unit = {}, val preparing: () -> Unit = {}, private val bundled: ((String) -> Unit)? = null,
) {
    fun script(text: String) = (bundled ?: command)(text)
}

/** The sandbox of one task: waits until it is ready, says what changed about the network and holds the jobs. */
internal class SandboxSession(
    val port: SandboxPort, private val workspaceOf: () -> String, val seesPictures: Boolean = false, val news: SandboxNews = SandboxNews(),
    private val folderAccess: Boolean = false, private val waitMs: Long = 120_000,
) {
    val jobs = BackgroundJobs { argv, cwd, maxSeconds ->
        try {
            port.openProcess(workspaceOf(), argv, cwd, maxSeconds = maxSeconds)
        } catch (e: SandboxError) {
            if (e.code != "sandbox_stdio_unsupported") throw e
            throw SandboxError("background_unsupported", "This device cannot run background commands; run it in the foreground instead.", recoverable = true)
        }
    }
    private val lastNetwork = AtomicReference<Boolean>()

    val supported: Boolean get() = port.status() !is SandboxStatus.Unsupported

    /** Null when this task may not touch the folders of the user. */
    val folders: FolderFiles? get() = port.folderFiles.takeIf { folderAccess }

    /** Runs [block] with the name of the workspace. What it refuses with a [SandboxError] becomes the answer of the tool. */
    suspend fun run(block: suspend (workspace: String) -> ToolExecution): ToolExecution {
        val ready = when (val status = ready()) {
            is SandboxStatus.Ready -> status
            is SandboxStatus.Unsupported -> return fail("sandbox_unavailable", "These tools are not supported on this device. Do the task without them.", recoverable = false)
            else -> return fail("sandbox_unavailable", "The Linux environment is not ready yet (${told(status)}). Try again in a minute, or do the task without these tools.")
        }
        val note = networkNote(ready.network)
        val result = try { block(workspaceOf()) } catch (e: SandboxError) { refusal(e) }
        return if (note == null) result else result.plus("networkNote", note)
    }

    /** [run] for work on files. It keeps a reset of the sandbox waiting, and off the thread of the caller. */
    suspend fun onFiles(block: suspend (workspace: String) -> ToolExecution): ToolExecution = run { workspace -> port.tree.shared { withContext(Dispatchers.IO) { block(workspace) } } }

    suspend fun ready(): SandboxStatus {
        val status = port.status()
        if (status is SandboxStatus.Ready || status is SandboxStatus.Unsupported) return status
        news.preparing()
        return port.awaitReady(waitMs)
    }

    private fun told(status: SandboxStatus) = when (status) {
        is SandboxStatus.Installing -> "installing, ${status.percent}%"
        is SandboxStatus.Broken -> "broken: ${status.reason}"
        else -> "not installed"
    }

    private fun networkNote(now: Boolean): String? {
        val before = lastNetwork.getAndSet(now)
        return when {
            before == null || before == now -> null
            now -> "Network access for the sandbox was turned on since your last sandbox call."
            else -> "Network access for the sandbox was turned off since your last sandbox call; commands can no longer reach the internet."
        }
    }

    /** From half of the allowed size on. */
    fun sizeHint(workspace: String): String? {
        val most = port.workspaceMaxBytes()
        if (port.workspaceBytes(workspace) <= most / 2) return null
        return "The workspace uses more than ${gb(most / 2)} GB; delete files you no longer need (over ${gb(most)} GB, writing is refused)."
    }

    private fun gb(bytes: Long) = if (bytes % GB == 0L) "${bytes / GB}" else "%.1f".format(java.util.Locale.ROOT, bytes.toDouble() / GB)

    private companion object {
        const val GB = 1L shl 30
    }
}

internal fun refusal(e: SandboxError): ToolExecution = fail(e.code, e.message ?: e.code, e.recoverable)

internal fun ToolExecution.plus(field: String, text: String): ToolExecution = with(content = JsonObject(content + (field to JsonPrimitive(text))))

/** Puts [more] behind the hint that is there already. */
internal fun ToolExecution.hinted(more: String?): ToolExecution =
    if (more == null || content["ok"] != JsonPrimitive(true)) this else plus("hint", listOfNotNull((content["hint"] as? JsonPrimitive)?.content, more).joinToString(" "))
