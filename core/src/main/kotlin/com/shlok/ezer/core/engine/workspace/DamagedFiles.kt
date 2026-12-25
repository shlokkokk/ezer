package com.shlok.ezer.core.engine.workspace

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Keeps a file that cannot be read any more under another name beside it, so that a new one can be written. */
object DamagedFiles {
    /** Copy and move throw when they fail, the renames give null. The tags are saved names. */
    enum class Quarantine(internal val tag: String) {
        CopyCorrupt("corrupt"), RenameCorrupt("corrupt"), RenameBad("bad"), MoveBroken("broken")
    }

    private val seconds = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.US)

    /** Without [dedupe] an earlier copy with the same name is replaced, or is an error for [Quarantine.CopyCorrupt]. */
    fun quarantine(
        file: File, style: Quarantine, now: Long = System.currentTimeMillis(), dedupe: Boolean = true,
        zone: ZoneId = ZoneId.systemDefault(),
    ): File? = FileLocks.holding(file) {
        val stamp = if (style == Quarantine.MoveBroken) seconds.format(Instant.ofEpochMilli(now).atZone(zone)) else now.toString()
        val prefix = "${file.name}.${style.tag}-"
        val plain = File(file.absoluteFile.parentFile, prefix + stamp)
        if (style == Quarantine.CopyCorrupt && dedupe) copyFromBefore(file, prefix, stamp)?.let { return@holding it }
        val kept = if (dedupe) firstFree(plain) else plain
        when (style) {
            Quarantine.CopyCorrupt -> Files.copy(file.toPath(), kept.toPath()).toFile()
            Quarantine.RenameCorrupt, Quarantine.RenameBad -> kept.takeIf { file.renameTo(it) }
            Quarantine.MoveBroken -> Files.move(file.toPath(), kept.toPath(), REPLACE_EXISTING).toFile()
        }
    }

    private fun firstFree(plain: File): File =
        (sequenceOf(plain) + generateSequence(1) { it + 1 }.map { File(plain.path + "-$it") })
            .first { !Files.exists(it.toPath(), NOFOLLOW_LINKS) }

    /** The original of a copy stays, so the next start finds the same damage again. One copy of it is enough. */
    private fun copyFromBefore(file: File, prefix: String, stamp: String): File? =
        file.absoluteFile.parentFile.listFiles { f ->
            f.name.startsWith(prefix) && !f.name.startsWith(prefix + stamp) && f.length() == file.length()
        }.orEmpty().firstOrNull { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) && sameContent(it, file) }

    private fun sameContent(a: File, b: File): Boolean = try {
        a.readBytes().contentEquals(b.readBytes())
    } catch (_: IOException) {
        false
    }
}
