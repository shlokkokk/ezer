package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.workspace.SandboxError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Saves a screenshot as a new file of the workspace. */
internal class ScreenshotFiles(private val port: SandboxPort, private val workspaceOf: () -> String) {

    /** The path it has now. */
    suspend fun save(path: String, png: ByteArray): String {
        val workspace = workspaceOf()
        val place = FilePlaces(port, workspace).find(path, forWrite = true)
        if (!place.path.endsWith(".png", ignoreCase = true)) refuse("invalid_arguments", "savePath: must be a new .png file under /workspace")
        if (png.isEmpty() || png.size > MAX_BYTES) refuse("file_too_large", "The screenshot must be nonempty and at most ${MAX_BYTES shr 20} MB.")
        return port.tree.shared {
            withContext(Dispatchers.IO) {
                val most = port.workspaceMaxBytes()
                if (port.freeBytes() - png.size < KEEP_FREE || port.workspaceBytes(workspace) + png.size > most) refuse("storage_low", "There is not enough free storage to save the screenshot.")
                port.files.createNew(place.root, place.rel).use { file ->
                    try {
                        for (from in png.indices step PIECE) {
                            ensureActive()
                            file.write(png.copyOfRange(from, minOf(from + PIECE, png.size)))
                        }
                        ensureActive()
                    } catch (e: Exception) {
                        runCatching { file.delete() }
                        throw if (e is CancellationException) e else SandboxError("save_failed", "The screenshot could not be saved.", recoverable = true)
                    }
                }
                place.path
            }
        }
    }

    private fun refuse(code: String, why: String): Nothing = throw SandboxError(code, why, recoverable = true)

    private companion object {
        const val MAX_BYTES = 20 shl 20
        const val KEEP_FREE = 500L shl 20
        const val PIECE = 256 * 1024
    }
}
