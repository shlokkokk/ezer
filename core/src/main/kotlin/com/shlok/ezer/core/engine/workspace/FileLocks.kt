package com.shlok.ezer.core.engine.workspace

import java.io.File
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock

/**
 * One lock per file name for the whole process, because two stores may save the same file without knowing each other.
 * A fixed set of locks shared by all names, so nothing piles up; two names on one lock only wait for each other.
 */
internal object FileLocks {
    private val locks = Array(64) { ReentrantLock() }

    fun <T> holding(vararg files: File, block: () -> T): T {
        // Always in the same order, or two callers could wait for each other.
        val mine = files.map { Math.floorMod(keyOf(it).hashCode(), locks.size) }.distinct().sorted().map { locks[it] }
        mine.forEach { it.lock() }
        try {
            return block()
        } finally {
            mine.forEach { it.unlock() }
        }
    }

    /** The same for every way to write the path. A link in the last place is a name of its own, saving replaces it. */
    private fun keyOf(file: File): String {
        val full = file.absoluteFile
        val folder = full.parentFile ?: return full.path
        return try {
            File(folder.canonicalFile, full.name).path
        } catch (_: IOException) {
            full.path
        }
    }
}
