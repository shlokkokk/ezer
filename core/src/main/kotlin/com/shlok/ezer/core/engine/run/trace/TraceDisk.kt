package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.engine.workspace.FileSaver
import com.shlok.ezer.core.engine.workspace.FolderQuota
import java.io.File
import java.io.IOException

/** There is no room for [block], even after all older traces that nobody reads are gone. */
internal class TraceDiskFull(val block: String) : IOException("Trace storage limit")

/**
 * The room for all traces together. Older ones make place for new ones. Every running trace has [ROOT_ROOM] set aside for its first file,
 * so that it can always say why it stopped.
 */
internal class TraceDisk(private val directory: File, private var limit: Long) {
    private val running = HashSet<File>()
    private val readers = HashMap<File, Int>()

    /** Counted on from the last look at the disk. Below zero after the limit became smaller than what must stay. */
    private var free = 0L

    /** False when this trace is there already or no room is left. */
    @Synchronized fun open(dir: File): Boolean {
        if (dir.exists() || !makeRoom(ROOT_ROOM)) return false
        directory.mkdirs()
        if (!dir.mkdir()) return false
        running += dir
        free -= ROOT_ROOM
        return true
    }

    @Synchronized fun close(dir: File) {
        if (running.remove(dir)) {
            free += setAside(dir)
            if (!rootOf(dir).isFile) FolderQuota.delete(dir)
        }
        if (free < 0) lookAgain(0)
    }

    @Synchronized fun remove(dir: File) {
        if (!dir.exists()) return
        FolderQuota.delete(dir)
        lookAgain(0)
    }

    @Synchronized fun setLimit(bytes: Long) {
        require(bytes > 0) { "the limit must be positive" }
        limit = bytes
        lookAgain(0)
    }

    /** While [read] runs, the trace is not removed. */
    fun <T> reading(dir: File, read: () -> T): T {
        synchronized(this) {
            if (!dir.isDirectory) throw IOException("Trace no longer available")
            readers.merge(dir, 1, Int::plus)
        }
        try {
            return read()
        } finally {
            synchronized(this) {
                readers.computeIfPresent(dir) { _, count -> (count - 1).takeIf { it > 0 } }
                if (free < 0) lookAgain(0)
            }
        }
    }

    @Synchronized fun write(dir: File, file: File, bytes: ByteArray, block: String) {
        val counted = if (file == rootOf(dir)) ROOT_ROOM else 0L
        val more = maxOf(bytes.size.toLong(), counted) - maxOf(file.length(), counted)
        if (more > 0 && !makeRoom(more)) throw TraceDiskFull(block)
        val temp = FileSaver.tempFor(file)
        try {
            FileSaver.write(file, bytes, durable = false, temp = temp)
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
        free -= more
    }

    private fun makeRoom(bytes: Long): Boolean {
        if (free < bytes) lookAgain(bytes)
        return free >= bytes
    }

    /** Counts what is on the disk and removes the oldest traces until [needed] bytes are free. */
    private fun lookAgain(needed: Long) {
        val traces = directory.listFiles().orEmpty().filter { it.isDirectory && RUN_ID.matches(it.name) }
        val sizes = traces.associateWith(FolderQuota::sizeOf)
        free = limit - sizes.values.sum() - running.sumOf(::setAside)
        if (free < needed) free += FolderQuota.evict(traces.filter { it !in running && it !in readers }.sortedBy(File::lastModified), sizes, needed - free)
    }

    private fun setAside(dir: File) = maxOf(0L, ROOT_ROOM - rootOf(dir).length())

    companion object {
        val RUN_ID = Regex("[A-Za-z0-9_-]{1,80}")
        private const val ROOT_ROOM = 1_024L

        fun rootOf(dir: File) = File(dir, "root.pb")
    }
}
