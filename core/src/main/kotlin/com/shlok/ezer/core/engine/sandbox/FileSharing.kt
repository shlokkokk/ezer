package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.sandbox.FolderFiles
import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.workspace.SandboxError
import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import java.io.File
import kotlinx.serialization.json.put

/** `share_file`: gives a file of the workspace to the user. */
internal class FileSharing(private val session: SandboxSession, private val folders: FolderTexts) {
    private val port = session.port

    suspend fun share(workspace: String, path: String, name: String?, download: Boolean, folderPath: String?, expectedSha256: String?): ToolExecution {
        if (folderPath != null) {
            val (file, _) = check(port, workspace, path, null)
            return folders.save(folderPath, small(workspace, file, path), expectedSha256)
        }
        val (file, shown) = check(port, workspace, path, name)
        val given = port.share(file, shown, download)
        return ok { put(if (download) "savedAs" else "shown", given) }
    }

    /** Read through the gate, so that a file that turned into a link after the check is refused. */
    private fun small(workspace: String, file: File, path: String): ByteArray {
        val (root, _) = port.hostRoot(workspace, SandboxPaths.WORKSPACE, false) ?: throw outside()
        val rel = file.canonicalFile.toRelativeString(root.canonicalFile)
        return naming(path) { port.files.openRead(root, rel) }.use {
            if (it.size > FolderFiles.MAX_BYTES) throw FolderTexts.tooLarge()
            it.read(0, it.size.toInt())
        }
    }

    companion object {
        const val MAX_BYTES = 100L shl 20

        /** The file and the name it gets. Everything that may leave the workspace goes through here. */
        fun check(port: SandboxPort, workspace: String, path: String, name: String?): Pair<File, String> {
            val clean = SandboxPaths.normalize(path.trim())?.takeIf(SandboxPaths::isWritable)
                ?: throw SandboxError("path_outside_workspace", "Only files inside ${SandboxPaths.WORKSPACE} can be shared.", recoverable = true)
            val file = port.hostPath(workspace, clean, false) ?: throw outside()
            if (!file.exists()) throw SandboxError("file_not_found", "$clean does not exist.", recoverable = true)
            if (!file.isFile) throw SandboxError("not_a_file", "$clean is not a regular file.", recoverable = true)
            if (file.length() > MAX_BYTES) {
                throw SandboxError("file_too_large", "$clean is ${file.length() shr 20} MB; at most ${MAX_BYTES shr 20} MB can be shared.", recoverable = true)
            }
            val wanted = name ?: file.name
            if (wanted.isBlank() || !SandboxPaths.plainName(wanted)) {
                throw SandboxError("invalid_arguments", "name: must be a plain file name without control characters", recoverable = true)
            }
            return file to FileNames.fit(wanted)
        }

        private fun outside() = SandboxError("path_outside_workspace", "Only files inside ${SandboxPaths.WORKSPACE} can be shared; links that lead outside are refused.", recoverable = true)
    }
}
