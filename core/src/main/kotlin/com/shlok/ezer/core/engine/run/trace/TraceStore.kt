package com.shlok.ezer.core.engine.run.trace

import java.io.File
import java.io.IOException

/**
 * All traces of this phone. They have a folder of their own: the records of tasks may be copied for tests, what was sent to a model
 * never is. [byteLimit] is for the texts of one task, [storageLimitBytes] for all files together.
 */
class TraceStore(private val directory: File, private val byteLimit: Int = 8 * 1024 * 1024, storageLimitBytes: Long = DEFAULT_LIMIT_MIB * MIB) {
    private val disk = TraceDisk(directory, storageLimitBytes)
    private val running = HashMap<String, RunTrace>()

    fun setStorageLimit(bytes: Long) = disk.setLimit(bytes)

    /** Null when nothing can be recorded. A task never fails because of that. */
    @Synchronized fun start(id: String): RunTrace? {
        if (id in running || !TraceDisk.RUN_ID.matches(id)) return null
        val dir = File(directory, id)
        try {
            if (!disk.open(dir)) return null
            val archive = TraceArchive(dir, disk)
            archive.prepare()
            return RunTrace(archive, byteLimit).also { running[id] = it }
        } catch (e: IOException) {
            disk.close(dir)
            return null
        }
    }

    @Synchronized fun finish(trace: RunTrace?) {
        if (trace != null && running.remove(trace.archive.runId, trace)) end(trace, null)
    }

    /** The user switched recording off. What is there stays. */
    @Synchronized fun stopAll() {
        val all = running.values.toList()
        running.clear()
        all.forEach { end(it, "recording_disabled") }
    }

    private fun end(trace: RunTrace, reason: String?) = try { trace.finish(reason) } finally { disk.close(trace.archive.dir) }

    /** For good. A trace that is still written ends first. */
    @Synchronized fun delete(id: String) {
        if (!TraceDisk.RUN_ID.matches(id)) return
        running.remove(id)?.let { end(it, "deleted") }
        disk.remove(File(directory, id))
    }

    /** Whether more may come. A page that shows the trace then reads it again. */
    @Synchronized fun recording(id: String): Boolean = id in running

    fun archive(id: String): TraceArchive? = if (TraceDisk.RUN_ID.matches(id)) TraceArchive(File(directory, id), disk).takeIf { it.root.isFile } else null

    companion object {
        const val DEFAULT_LIMIT_MIB = 100
        const val MIB = 1_048_576L
    }
}
