package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.workspace.SandboxError
import com.shlok.ezer.core.workspace.WorkspaceFileGate
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.PatternSyntaxException
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal class FindLimits(val hits: Int = 100, val files: Int = 5000, val bytes: Long = 64L shl 20, val fileBytes: Long = 8L shl 20, val timeMs: Long = 10_000, val textChars: Int = 300)

/** `list_files` and `search_files`. */
internal class FileFinder(private val gate: WorkspaceFileGate, private val limits: FindLimits = FindLimits()) {

    fun list(place: FilePlace, glob: String?, recursive: Boolean, maxEntries: Int): ToolExecution {
        val fits = FileWalk.matcher(glob)
        val start = attributes(place)
        val walked = when {
            start == null -> Walked(emptyList(), 0, false)
            start.isDirectory -> FileWalk.below(File(place.root, place.rel), recursive)
            else -> null
        }
        if (walked == null) {
            val asked = fits(place.path.substringAfterLast('/'))
            return ok { putJsonArray("entries") { if (asked) add(entry(place.path, start!!)) }; put("truncated", false) }
        }
        val all = walked.found.filter { fits(it.path) }
        val more = walked.cut || all.size > maxEntries
        return ok {
            putJsonArray("entries") { all.take(maxEntries).forEach { add(entry("${place.path}/${it.path}", it.attributes)) } }
            put("truncated", more)
            val hints = listOfNotNull(
                "Only the first ${minOf(maxEntries, all.size)} entries are listed. Narrow it with path or glob, or raise maxEntries (at most 1000).".takeIf { more },
                lockedHint(walked.locked),
            )
            if (hints.isNotEmpty()) put("hint", hints.joinToString(" "))
        }
    }

    /**
     * The search runs on its own thread: on some systems the pattern engine cannot be interrupted, and then only the wait can end.
     * Cancelling ends the wait at once.
     */
    suspend fun search(place: FilePlace, pattern: String, glob: String?): ToolExecution {
        val regex = try {
            Regex(pattern)
        } catch (e: PatternSyntaxException) {
            throw ArgError("pattern", "not a valid regular expression: ${e.description}")
        }
        val fits = FileWalk.matcher(glob)
        val start = attributes(place)
        val search = Search(place, regex, fits, start?.isDirectory)
        val done = CompletableDeferred<Unit>()
        thread(isDaemon = true, name = "sandbox-search", priority = Thread.MIN_PRIORITY) {
            try {
                search.run()
                done.complete(Unit)
            } catch (e: Throwable) {
                done.completeExceptionally(e)
            }
        }
        try {
            withTimeoutOrNull(limits.timeMs + GRACE_MS) { done.await() } ?: search.note("time")
        } finally {
            search.stop.set(true)
        }
        return search.result()
    }

    private inner class Search(private val place: FilePlace, private val regex: Regex, private val fits: (String) -> Boolean, private val isFolder: Boolean?) {
        val stop = AtomicBoolean()
        private val deadline = System.nanoTime() + limits.timeMs * 1_000_000
        private val hits = ArrayList<JsonObject>()
        private var why: String? = null
        private var locked = 0

        fun run() {
            val paths = when (isFolder) {
                null -> return
                false -> if (fits(place.path.substringAfterLast('/'))) listOf("") else return
                true -> {
                    val walked = FileWalk.below(File(place.root, place.rel), recursive = true) { inTime() }
                    locked = walked.locked
                    if (walked.cut) note(if (inTime()) "files" else "time")
                    walked.found.filter { it.attributes.isRegularFile && fits(it.path) }.map { it.path }
                }
            }
            var files = 0
            var bytes = 0L
            for (path in paths) {
                if (!inTime()) return note("time")
                if (++files > limits.files) return note("files")
                val rel = if (path.isEmpty()) place.rel else "${place.rel}/$path".removePrefix("/")
                val shown = if (path.isEmpty()) place.path else "${place.path}/$path"
                // A file can vanish or turn into a link since the walk. Then it is not searched.
                val content = try {
                    gate.openRead(place.root, rel).use { if (it.size > limits.fileBytes) null else it.read(0, it.size.toInt()) }
                } catch (_: SandboxError) {
                    null
                } catch (_: java.io.IOException) {
                    null
                } ?: continue
                bytes += content.size
                if (bytes > limits.bytes) return note("bytes")
                val text = decode(content) ?: continue
                try {
                    if (!lines(shown, text)) return
                } catch (_: OutOfTime) {
                    return note("time")
                }
            }
        }

        private fun lines(shown: String, text: String): Boolean {
            var number = 0
            for (line in text.removeSuffix("\n").lineSequence()) {
                number++
                val hit = regex.find(Watched(line)) ?: continue
                synchronized(this) {
                    if (hits.size >= limits.hits) {
                        why = why ?: "hits"
                        return false
                    }
                    hits += buildJsonObject { put("file", shown); put("line", number); put("text", around(line, hit.range.first)) }
                }
            }
            return true
        }

        /** The part with the hit, when the line is too long to show. */
        private fun around(line: String, at: Int): String {
            if (line.length <= limits.textChars) return line
            var from = (at - limits.textChars / 3).coerceIn(0, line.length - limits.textChars)
            var to = from + limits.textChars
            if (from > 0 && line[from].isLowSurrogate()) from++
            if (to < line.length && line[to].isLowSurrogate()) to--
            return line.substring(from, to)
        }

        @Synchronized fun note(reason: String) { why = why ?: reason }

        @Synchronized fun result(): ToolExecution {
            val found = hits.toList()
            val hints = listOfNotNull(HINTS[why]?.invoke(limits), lockedHint(locked))
            return ok {
                putJsonArray("matches") { found.forEach { add(it) } }
                put("truncated", why != null)
                if (hints.isNotEmpty()) put("hint", hints.joinToString(" "))
            }
        }

        private fun inTime() = !stop.get() && System.nanoTime() < deadline

        /** Lets a slow pattern look at the clock with every step it takes. */
        private inner class Watched(private val text: CharSequence) : CharSequence {
            private var steps = 0
            override val length get() = text.length
            override fun get(index: Int): Char {
                if (++steps and 1023 == 0 && !inTime()) throw OutOfTime()
                return text[index]
            }
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)
            override fun toString() = text.toString()
        }
    }

    private class OutOfTime : RuntimeException(null, null, false, false)

    /** Null for a workspace that nothing was put into yet. */
    private fun attributes(place: FilePlace): BasicFileAttributes? {
        val file = File(place.root, place.rel)
        return try {
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: java.io.IOException) {
            if (place.rel.isEmpty()) null else throw SandboxError("file_not_found", "${place.path} does not exist.", recoverable = true)
        }
    }

    private fun entry(path: String, attributes: BasicFileAttributes) = buildJsonObject {
        put("path", path)
        put("type", if (attributes.isRegularFile) "file" else if (attributes.isDirectory) "dir" else if (attributes.isSymbolicLink) "link" else "other")
        if (attributes.isRegularFile) put("size", attributes.size())
        put("mtime", attributes.lastModifiedTime().toInstant().toString())
    }

    private fun lockedHint(locked: Int) = if (locked == 0) null else "$locked folders could not be read and were left out."

    private companion object {
        const val GRACE_MS = 1000L
        val HINTS: Map<String, (FindLimits) -> String> = mapOf(
            "hits" to { l -> "Only the first ${l.hits} matches are listed. Narrow the pattern, path or glob." },
            "files" to { _ -> "There are too many files to search them all. Narrow it with path or glob." },
            "bytes" to { l -> "Stopped after ${l.bytes shr 20} MB. Narrow it with path or glob." },
            "time" to { l -> "Stopped after ${l.timeMs / 1000} seconds. Use a simpler pattern, or narrow it with path or glob." },
        )
    }
}
