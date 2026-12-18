package com.shlok.ezer.core.workspace

import java.io.File

object DirQuota {
    fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    
    fun evict(oldestFirst: List<File>, sizes: Map<File, Long>, need: Long): Long {
        var freed = 0L
        for (dir in oldestFirst) {
            if (freed >= need) break
            if (dir.deleteRecursively()) freed += sizes[dir] ?: 0L
        }
        return freed
    }
}
