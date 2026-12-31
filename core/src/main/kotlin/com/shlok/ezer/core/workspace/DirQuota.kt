package com.shlok.ezer.core.workspace

import java.io.File
import java.nio.file.Files
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

object DirQuota {
    /** Links count 0 and are not followed. */
    fun sizeOf(dir: File): Long = dir.walkTopDown().onEnter { !isLink(it) }.filter { it.isFile && !isLink(it) }.sumOf { it.length() }

    /** Deletes [dir] and what is in it. A link is removed itself; File.deleteRecursively would empty the folder behind it. */
    @OptIn(ExperimentalPathApi::class)
    fun delete(dir: File): Boolean = runCatching { dir.toPath().deleteRecursively() }.isSuccess

    fun evict(oldestFirst: List<File>, sizes: Map<File, Long>, need: Long): Long {
        var freed = 0L
        for (dir in oldestFirst) {
            if (freed >= need) break
            if (delete(dir)) freed += sizes[dir] ?: 0L
        }
        return freed
    }

    private fun isLink(file: File) = Files.isSymbolicLink(file.toPath())
}
