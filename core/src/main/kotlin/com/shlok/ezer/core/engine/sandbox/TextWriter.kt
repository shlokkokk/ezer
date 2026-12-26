package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.workspace.SandboxError
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

/** `write_file` and `edit_file`. A file is always replaced as a whole, so nobody ever sees half of it. */
internal class TextWriter(private val sandbox: SandboxPort, private val workspace: String) {
    private val gate = sandbox.files

    fun write(place: FilePlace, content: String, append: Boolean, expectedSha256: String?): ToolExecution {
        val bytes = content.toByteArray()
        makeRoom(bytes.size.toLong())
        val old = current(place, needed = false)
        check(place, old?.first, expectedSha256)
        // Kept in memory only up to a sane size. Beyond it the end is written in place.
        if (append && old == null && exists(place)) return appendInPlace(place, bytes)
        val whole = if (append && old != null) old.first + bytes else bytes
        gate.replace(place.root, place.rel, whole, old?.second ?: PRIVATE)
        return ok {
            put("path", place.path); put("bytesWritten", bytes.size); put("size", whole.size); put("sha256", sha256(whole))
        }
    }

    fun edit(place: FilePlace, old: String, new: String, count: Int, expectedSha256: String?): ToolExecution {
        val (bytes, mode) = current(place, needed = true)!!
        check(place, bytes, expectedSha256)
        val text = decode(bytes) ?: return notText(place.path, bytes.size.toLong(), bytes.copyOf(minOf(bytes.size, TextReader.SNIFF)))
        val swap = TextSwap(place.path, text, old, count)
        if (!swap.fits) return swap.mismatch()
        val changed = swap.swapped(new).toByteArray()
        makeRoom((changed.size - bytes.size).coerceAtLeast(0).toLong())
        gate.replace(place.root, place.rel, changed, mode)
        return ok {
            put("path", place.path); put("replacements", count); put("size", changed.size); put("sha256", sha256(changed))
        }
    }

    /** Content and mode, or null when there is no such file or, if it is not [needed], when it is too large to keep in memory. */
    private fun current(place: FilePlace, needed: Boolean): Pair<ByteArray, Int>? {
        val file = try {
            naming(place.path) { gate.openRead(place.root, place.rel) }
        } catch (e: SandboxError) {
            if (e.code == "file_not_found" && !needed) return null
            throw e
        }
        return file.use {
            if (it.size > TextReader.MAX_WHOLE) {
                if (!needed) return null
                throw SandboxError("file_too_large", "${place.path} is over ${TextReader.MAX_WHOLE shr 20} MB; change it with a command instead.", recoverable = true)
            }
            it.read(0, it.size.toInt()) to modeOf(File(place.root, place.rel))
        }
    }

    private fun exists(place: FilePlace) = try {
        gate.openRead(place.root, place.rel).close()
        true
    } catch (e: SandboxError) {
        if (e.code != "file_not_found") throw e
        false
    }

    private fun appendInPlace(place: FilePlace, bytes: ByteArray): ToolExecution = gate.openWrite(place.root, place.rel, append = true).use {
        it.write(bytes)
        ok { put("path", place.path); put("bytesWritten", bytes.size); put("size", it.currentSize()) }
    }

    private fun check(place: FilePlace, now: ByteArray?, expected: String?) {
        if (expected == null) return
        val why = when {
            now == null && !exists(place) -> "${place.path} no longer exists. Nothing was written."
            now == null || !sha256(now).equals(expected.trim(), ignoreCase = true) ->
                "${place.path} changed since it was read (sha256 differs). Nothing was written; read it again and reconcile the changes."
            else -> return
        }
        throw SandboxError("file_changed", why, recoverable = true)
    }

    private fun makeRoom(more: Long) {
        val most = sandbox.workspaceMaxBytes()
        if (sandbox.workspaceBytes(workspace) + more > most) {
            throw SandboxError("storage_low", "This conversation's files would take more than ${most shr 30} GB. Delete files that are not needed any more first.", recoverable = false)
        }
        if (sandbox.freeBytes() - more < KEEP_FREE) {
            throw SandboxError("storage_low", "The phone has less than ${KEEP_FREE shr 20} MB of free storage. Nothing was written.", recoverable = false)
        }
    }

    private fun modeOf(file: File): Int = try {
        Files.getPosixFilePermissions(file.toPath(), NOFOLLOW_LINKS).sumOf { 256 shr it.ordinal }
    } catch (_: IOException) {
        PRIVATE
    }

    companion object {
        const val PRIVATE = 384 // 0600
        const val KEEP_FREE = 50L shl 20
    }
}

/** All places of [old] in [text], from left to right and none inside another. There have to be [count] of them. */
internal class TextSwap(private val path: String, private val text: String, private val old: String, private val count: Int) {
    private val places = generateSequence(text.indexOf(old)) { text.indexOf(old, it + old.length) }.takeWhile { it >= 0 }.toList()

    val fits = places.size == count

    fun swapped(new: String): String = buildString(text.length + (new.length - old.length).coerceAtLeast(0) * count) {
        var at = 0
        for (start in places) {
            append(text, at, start).append(new)
            at = start + old.length
        }
        append(text, at, text.length)
    }

    fun mismatch(): ToolExecution {
        val why = if (places.isEmpty()) "old was not found in $path (it must match exactly, including whitespace and line breaks)."
        else "old matches ${places.size} times in $path, but count is $count. Include more surrounding text to pick one place, or set count to ${places.size} to replace them all."
        return ToolExecution(JsonObject(fail("match_count_mismatch", "$why Nothing was written.").content + ("matches" to JsonPrimitive(places.size))))
    }
}
