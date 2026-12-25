package com.shlok.ezer.core.engine.workspace

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.FileVisitResult.CONTINUE
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Keeps folders of records below a size. Links are counted and removed as links, never what they point to. */
object FolderQuota {
    fun sizeOf(dir: File): Long {
        var sum = 0L
        walk(dir) { _, attributes -> if (attributes.isRegularFile) sum += attributes.size() }
        return sum
    }

    /** Deletes [oldestFirst] until [need] bytes are free. Counts only what is gone because of this call. */
    fun evict(oldestFirst: List<File>, sizes: Map<File, Long>, need: Long): Long {
        var freed = 0L
        for (dir in oldestFirst) {
            if (freed >= need) break
            if (exists(dir) && delete(dir)) freed += sizes[dir] ?: 0
        }
        return freed
    }

    private fun delete(dir: File): Boolean {
        walk(dir, leaving = { it.toFile().delete() }) { path, _ -> path.toFile().delete() }
        return !exists(dir)
    }

    private fun exists(file: File) = Files.exists(file.toPath(), NOFOLLOW_LINKS)

    /** Visits everything but folders, then each folder on [leaving] it. What cannot be read is skipped. */
    private fun walk(dir: File, leaving: (Path) -> Unit = {}, visit: (Path, BasicFileAttributes) -> Unit) {
        Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult = CONTINUE.also { visit(file, attrs) }
            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = CONTINUE
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult = CONTINUE.also { leaving(dir) }
        })
    }
}
