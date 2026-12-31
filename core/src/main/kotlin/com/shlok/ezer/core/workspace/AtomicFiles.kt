package com.shlok.ezer.core.workspace

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Locale

object AtomicFiles {
    enum class Move {
        
        Rename,
        
        Atomic,
        
        AtomicThenRename,
    }

    enum class Fallback {
        
        None,
        
        WriteDirect,
        
        DeleteAndRetry,
    }

    
    fun tempFor(target: File): File = File(target.parentFile, target.name + ".tmp")

    
    fun write(
        target: File,
        bytes: ByteArray,
        durable: Boolean,
        move: Move = Move.Atomic,
        fallback: Fallback = Fallback.None,
        temp: File = tempFor(target),
    ): Boolean = locked(target) {
        if (durable) FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
        else temp.writeBytes(bytes)
        val moved = replace(temp, target, move)
        when (fallback) {
            Fallback.None -> moved
            Fallback.WriteDirect -> moved || run { target.writeBytes(bytes); temp.delete(); true }
            Fallback.DeleteAndRetry -> (moved || replaceAside(temp, target)).also { if (it) asideFor(target).delete() }
        }
    }

    
    fun write(
        target: File,
        text: String,
        durable: Boolean,
        move: Move = Move.Atomic,
        fallback: Fallback = Fallback.None,
        temp: File = tempFor(target),
    ): Boolean = write(target, text.toByteArray(Charsets.UTF_8), durable, move, fallback, temp)

    private class Lock { var users = 0 }

    private val locks = HashMap<String, Lock>()

    internal fun lockCount(): Int = synchronized(locks) { locks.size }

    /** One writer per target, because they share the temp name. The block only touches files and takes no other lock; an entry lives only while in use. */
    private inline fun <T> locked(target: File, block: () -> T): T {
        val absolute = target.absoluteFile
        // Only the folder is resolved: a link at the target is replaced itself.
        val key = File(absolute.parentFile?.canonicalFile, absolute.name).path
        val lock = synchronized(locks) { locks.getOrPut(key, ::Lock).also { it.users++ } }
        try {
            return synchronized(lock) { block() }
        } finally {
            synchronized(locks) { if (--lock.users == 0) locks.remove(key) }
        }
    }

    private fun asideFor(target: File): File = File(target.parentFile, target.name + ".old.tmp")

    /** Moves the target aside instead of deleting it, so it can come back when the new file cannot take its place. */
    private fun replaceAside(temp: File, target: File): Boolean {
        val full = Files.isDirectory(target.toPath(), LinkOption.NOFOLLOW_LINKS) && target.list()?.isEmpty() != true
        val aside = asideFor(target)
        if (full || !target.renameTo(aside)) return false
        if (temp.renameTo(target)) return true
        aside.renameTo(target)
        return false
    }

    private fun replace(temp: File, target: File, move: Move): Boolean = when (move) {
        Move.Rename -> temp.renameTo(target)
        Move.Atomic -> {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        }
        Move.AtomicThenRename -> try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            temp.renameTo(target)
        }
    }

    
    enum class Quarantine(internal val tag: String) {
        
        CopyCorrupt("corrupt"),
        
        RenameCorrupt("corrupt"),
        
        RenameBad("bad"),
        
        MoveBroken("broken"),
    }

    
    fun quarantine(file: File, style: Quarantine, now: Long = System.currentTimeMillis(), dedupe: Boolean = true): File? {
        val stamp = if (style == Quarantine.MoveBroken) SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(now) else now.toString()
        val base = "${file.name}.${style.tag}-$stamp"
        var backup = File(file.parentFile, base)
        var n = 1
        if (dedupe) while (backup.exists()) backup = File(file.parentFile, "$base-${n++}")
        return when (style) {
            Quarantine.CopyCorrupt -> { file.copyTo(backup); backup }
            Quarantine.RenameCorrupt, Quarantine.RenameBad -> backup.takeIf { file.renameTo(it) }
            Quarantine.MoveBroken -> { Files.move(file.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE); backup }
        }
    }
}
