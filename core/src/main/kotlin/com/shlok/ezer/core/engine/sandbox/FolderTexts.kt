package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.sandbox.FolderFiles
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.workspace.SandboxError
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

/** Text files in the folders the user gave to Ezer. Their paths are names, and nothing there is replaced without the hash of what was read. */
internal class FolderTexts(private val session: SandboxSession) {

    fun read(path: String, offset: Long, limit: Int): ToolExecution {
        val files = files(path)
        requireNotDownload(path)
        val bytes = files.read(path)
        if (decode(bytes) == null) return notText(path, bytes.size.toLong(), bytes.copyOf(minOf(bytes.size, TextReader.SNIFF)))
        val at = minOf(offset, bytes.size.toLong()).toInt()
        val from = at + if (at > 0) tails(bytes.copyOfRange(at, minOf(at + 3, bytes.size))) else 0
        val next = from + wholeEnd(bytes.copyOfRange(from, bytes.size), limit - (from - at), toTheEnd = true)
        return ok {
            put("path", path); put("size", bytes.size); put("offset", offset); put("content", String(bytes, from, next - from, Charsets.UTF_8))
            put("sha256", FolderFiles.hash(bytes)); put("eof", next >= bytes.size)
            if (next < bytes.size) put("nextOffset", next)
        }
    }

    fun write(path: String, content: ByteArray, append: Boolean, expectedSha256: String?): ToolExecution {
        small(content)
        val files = files(path)
        requireNotDownload(path)
        val now = files.write(path, content, expectedSha256?.trim()?.lowercase(), append)
        return ok { put("path", path); put("bytesWritten", content.size); put("size", now.size); put("sha256", FolderFiles.hash(now)) }
    }

    private fun requireNotDownload(path: String) {
        if (path == FolderFiles.DOWNLOAD || path.startsWith("${FolderFiles.DOWNLOAD}/")) {
            throw SandboxError("import_required", "Download is read-only. Use copy_device_file and work on the workspace copy.", recoverable = true)
        }
    }

    fun edit(path: String, old: String, new: String, count: Int, expectedSha256: String?): ToolExecution {
        val bytes = files(path).read(path)
        val hash = FolderFiles.hash(bytes)
        if (expectedSha256 != null && !hash.equals(expectedSha256.trim(), ignoreCase = true)) {
            throw SandboxError("file_changed", "$path changed since it was read (sha256 differs). Nothing was written; read it again and reconcile the changes.", recoverable = true)
        }
        val text = decode(bytes) ?: return notText(path, bytes.size.toLong(), bytes.copyOf(minOf(bytes.size, TextReader.SNIFF)))
        val swap = TextSwap(path, text, old, count)
        if (!swap.fits) return swap.mismatch()
        // The hash of what was changed goes along, so that nobody else's change in between is lost.
        val written = write(path, swap.swapped(new).toByteArray(), append = false, hash)
        return ToolExecution(JsonObject(written.content + ("replacements" to JsonPrimitive(count))))
    }

    /** Copies a text of the workspace into a folder. */
    fun save(path: String, content: ByteArray, expectedSha256: String?): ToolExecution {
        if (!FolderFiles.owns(path)) throw SandboxError("invalid_folder_path", "folderPath must be under a granted /folders path.", recoverable = true)
        small(content)
        if (decode(content) == null) throw SandboxError("not_text", "Only UTF-8 text is supported in granted folders.", recoverable = true)
        return write(path, content, append = false, expectedSha256).plus("savedAs", path)
    }

    private fun small(content: ByteArray) {
        if (content.size > FolderFiles.MAX_BYTES) throw tooLarge()
    }

    private fun files(path: String): FolderFiles {
        val files = session.folders ?: throw SandboxError("folder_access_denied", "Folder access is unavailable for this task.", recoverable = true)
        FolderFiles.parts(path)
        return files
    }

    companion object {
        fun tooLarge() = SandboxError("file_too_large", "Granted-folder text files are limited to 1 MiB.", recoverable = true)
    }
}
