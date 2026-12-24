package com.shlok.ezer.core.cap.sandbox

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import com.shlok.ezer.core.learn.knowledge.ScriptEntry
import com.shlok.ezer.core.workspace.SandboxError
import com.shlok.ezer.core.workspace.WorkspaceFileGate
import com.shlok.ezer.core.workspace.SandboxTree
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

fun interface PhoneCommandHandler {
    suspend fun call(tool: String, args: JsonObject): JsonObject
}

sealed interface SandboxStatus {
    data class Unsupported(val reason: String) : SandboxStatus
    data object NotInstalled : SandboxStatus
    data class Installing(val percent: Int, val step: String) : SandboxStatus
    data class Ready(val network: Boolean) : SandboxStatus
    data class Broken(val reason: String) : SandboxStatus
}

const val SANDBOX_WORKSPACE_MAX_BYTES = 4L shl 30

interface SandboxPort {
    val folderFiles: FolderFiles? get() = null

    
    val tree: SandboxTree

    fun status(): SandboxStatus

    
    fun networkAllowed(): Boolean = (status() as? SandboxStatus.Ready)?.network == true

    
    suspend fun run(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long, onProgress: (String) -> Unit): CommandResult

    
    /** [maxSeconds] ends the process after that time; 0 lets it run until it is closed or the sandbox is reset. */
    suspend fun openProcess(
        workspace: String, argv: List<String>, cwd: String? = null, environment: Map<String, String> = emptyMap(), maxSeconds: Int = 3600,
    ): SandboxProcess =
        throw SandboxError("sandbox_stdio_unsupported", "This device cannot run stdio MCP servers.", recoverable = true)

    
    suspend fun openShell(workspace: String, cols: Int = 80, rows: Int = 24): SandboxShell =
        throw SandboxError("sandbox_shell_unsupported", "This device cannot open a terminal.", recoverable = true)

    
    suspend fun runWithPhone(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long,
        onProgress: (String) -> Unit, phone: PhoneCommandHandler?): CommandResult =
        run(workspace, argv, cwd, timeoutMs, onProgress)

    
    fun hostPath(workspace: String, sandboxPath: String, forWrite: Boolean): File?

    
    val files: WorkspaceFileGate

    
    fun hostRoot(workspace: String, normalized: String, forWrite: Boolean): Pair<File, String>?

    
    suspend fun share(file: File, name: String, download: Boolean = false): String

    fun freeBytes(): Long
    fun workspaceBytes(workspace: String): Long

    
    fun workspaceMaxBytes(): Long = SANDBOX_WORKSPACE_MAX_BYTES

    
    fun saveOutput(workspace: String, text: String): String

    
    fun scriptManifest(skillPath: String): List<ScriptEntry>

    
    suspend fun awaitReady(timeoutMs: Long): SandboxStatus = status()

    
    suspend fun prepare() {}

    
    suspend fun verifyScript(skillPath: String, file: String): Boolean = true
}

interface SandboxProcess : Closeable {
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream

    
    fun awaitExit(timeoutMs: Long): Int? = null
}

interface SandboxShell : Closeable {
    val input: OutputStream
    val output: InputStream

    
    val exited: Deferred<Int>

    
    val revoked: StateFlow<Boolean>

    
    fun resize(cols: Int, rows: Int) {}
}
