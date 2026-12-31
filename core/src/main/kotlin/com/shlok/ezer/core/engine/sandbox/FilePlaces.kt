package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.engine.workspace.WorkspacePaths
import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.workspace.SandboxError
import java.io.File

/** Where a path of the model is on the phone. [path] is what the model reads, [root] and [rel] go to the file gate together. */
internal class FilePlace(val path: String, val root: File, val rel: String)

/** Turns the paths of one conversation into places. Opening them still goes through the gate, which follows no link. */
internal class FilePlaces(private val sandbox: SandboxPort, private val workspace: String) {
    fun find(path: String, forWrite: Boolean = false): FilePlace {
        val clean = WorkspacePaths.normalize(path.trim()) ?: throw outside()
        if (forWrite && !WorkspacePaths.isWritable(clean)) throw outside()
        val (root, rel) = sandbox.hostRoot(workspace, clean, forWrite) ?: throw outside()
        // The gate would refuse a link anyway. Asked here, the model hears that it leads outside.
        WorkspacePaths.resolveHost(root, rel) ?: throw outside()
        return FilePlace(clean, root, rel)
    }

    companion object {
        fun outside() = SandboxError(
            "path_outside_workspace",
            "Paths must stay inside /workspace (or /opt/ezer/skills for reading); links that lead outside are refused.",
            recoverable = true,
        )
    }
}

/** Refusals of the gate in words that name the file, so that the model knows which of its paths was meant. */
internal inline fun <T> naming(path: String, block: () -> T): T = try {
    block()
} catch (e: SandboxError) {
    throw when (e.code) {
        "file_not_found" -> SandboxError(e.code, "$path does not exist.", recoverable = true)
        "not_a_file" -> SandboxError(e.code, "$path is not a regular file (a directory, link or special file); list_files shows what is there.", recoverable = true)
        else -> e
    }
}
