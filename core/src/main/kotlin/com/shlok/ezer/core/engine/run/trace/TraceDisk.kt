package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.workspace.AtomicFiles
import java.io.File
import java.io.IOException

class TraceDiskFull(val block: String) : IOException("Trace storage limit reached while writing $block")

class TraceDisk(
    private val root: File,
    private var limitBytes: Long,
) {
    private val active = HashSet<String>()
    private val readers = HashMap<String, Int>()

    @Synchronized
    fun open(dir: File): Boolean {
        if (!RUN_ID.matches(dir.name)) return false
        if (dir.name in active) return false
        if (!root.exists() && !root.mkdirs()) return false
        if (!dir.exists() && !dir.mkdirs()) return false
        active.add(dir.name)
        return true
    }

    @Synchronized
    fun close(dir: File) {
        active.remove(dir.name)
        val rootPb = File(dir, "root.pb")
        if (dir.isDirectory && !rootPb.isFile) {
            dir.deleteRecursively()
        }
    }

    @Synchronized
    fun setLimit(bytes: Long) {
        limitBytes = bytes.coerceAtLeast(0L)
        evictIfNeeded(needed = 0L, protect = null)
    }

    fun <T> read(dir: File, block: () -> T): T {
        synchronized(this) {
            readers[dir.name] = (readers[dir.name] ?: 0) + 1
        }
        try {
            return block()
        } finally {
            synchronized(this) {
                val next = (readers[dir.name] ?: 1) - 1
                if (next <= 0) readers.remove(dir.name) else readers[dir.name] = next
            }
        }
    }

    @Synchronized
    fun write(dir: File, target: File, bytes: ByteArray, label: String) {
        val oldSize = if (target.isFile) target.length() else 0L
        val delta = (bytes.size.toLong() - oldSize).coerceAtLeast(0L)
        val reserve = if (target.name == "root.pb") 0L else ROOT_RESERVE
        if (!evictIfNeeded(delta + reserve, protect = dir.name)) {
            throw TraceDiskFull(label)
        }
        target.parentFile?.mkdirs()
        AtomicFiles.write(
            target,
            bytes,
            durable = false,
            move = AtomicFiles.Move.AtomicThenRename,
            fallback = AtomicFiles.Fallback.WriteDirect,
        )
    }

    private fun evictIfNeeded(needed: Long, protect: String?): Boolean {
        if (limitBytes <= 0L) return needed == 0L
        var used = totalBytes(root)
        if (used + needed <= limitBytes) return true

        val candidates = root.listFiles()
            ?.filter { it.isDirectory && it.name != protect && it.name !in active && (readers[it.name] ?: 0) == 0 }
            ?.sortedBy { it.lastModified() }
            .orEmpty()

        for (candidate in candidates) {
            val freed = totalBytes(candidate)
            if (candidate.deleteRecursively()) {
                used = (used - freed).coerceAtLeast(0L)
                if (used + needed <= limitBytes) return true
            }
        }
        return used + needed <= limitBytes
    }

    private fun totalBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        val RUN_ID: Regex = Regex("""^[a-zA-Z0-9_-]{1,80}$""")
        private const val ROOT_RESERVE: Long = 1024L
    }
}
