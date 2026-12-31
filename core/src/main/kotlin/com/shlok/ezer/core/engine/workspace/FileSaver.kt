package com.shlok.ezer.core.engine.workspace

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ

/**
 * Saves a whole file: the content goes to a temp file, which then takes the place of the old one.
 * Until that last step the old content stays. Savers of the same file wait for each other.
 */
object FileSaver {
    /** [Atomic] throws when it cannot move, the others report it as `false`. */
    enum class Move { Rename, Atomic, AtomicThenRename }

    /** What to do when the move did not work. */
    enum class Fallback { None, WriteDirect, DeleteAndRetry }

    /** The fixed name matters: backup leaves it out, and stores remove it with their file. */
    fun tempFor(target: File): File = File(target.parentFile, target.name + ".tmp")

    fun write(
        target: File, text: String, durable: Boolean, move: Move = Move.Atomic,
        fallback: Fallback = Fallback.None, temp: File = tempFor(target),
    ): Boolean = write(target, text.toByteArray(), durable, move, fallback, temp)

    /** True when [target] has the new content. Only with [durable] it is on the disk by then and survives a power loss. */
    fun write(
        target: File, bytes: ByteArray, durable: Boolean, move: Move = Move.Atomic,
        fallback: Fallback = Fallback.None, temp: File = tempFor(target),
    ): Boolean = FileLocks.holding(target, temp) {
        FileOutputStream(temp).use {
            it.write(bytes)
            if (durable) it.fd.sync()
        }
        val failure = tryMove(temp, target, move)
        val saved = when {
            fallback == Fallback.DeleteAndRetry -> setAsideAndMove(temp, target, moved = failure == null)
            failure == null -> true
            fallback == Fallback.WriteDirect -> true.also { overwrite(target, bytes); temp.delete() }
            else -> false
        }
        if (!saved && move == Move.Atomic) throw failure!!
        if (saved && durable) flushFolderOf(target)
        saved
    }

    /** Null when it worked. */
    private fun tryMove(from: File, to: File, how: Move): IOException? {
        val failure = if (how == Move.Rename) null else try {
            Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            return null
        } catch (e: IOException) {
            e
        }
        if (how != Move.Atomic && from.renameTo(to)) return null
        return failure ?: IOException("could not move ${from.name} to ${to.name}")
    }

    /** For a folder that takes no new names. Not one step: a crash in the middle leaves a mixed file. An error does not. */
    private fun overwrite(target: File, bytes: ByteArray) {
        val old = if (target.exists()) target.readBytes() else null
        try {
            put(target, bytes)
        } catch (e: IOException) {
            runCatching { if (old == null) target.delete() else put(target, old) }
            throw e
        }
    }

    private fun put(target: File, bytes: ByteArray) = RandomAccessFile(target, "rw").use {
        it.write(bytes)
        it.setLength(bytes.size.toLong())
        it.fd.sync()
    }

    /**
     * Moves the old file out of the way instead of deleting it, and back when the new one still cannot take its place.
     * One left behind by a crash goes as soon as there is a new file.
     */
    private fun setAsideAndMove(temp: File, target: File, moved: Boolean): Boolean {
        val aside = File(target.absoluteFile.parentFile, target.name + ".old.tmp")
        val saved = moved || temp.renameTo(target) || run {
            val old = !target.holdsEntries() && target.renameOver(aside)
            temp.renameTo(target).also { if (old && !it) aside.renameTo(target) }
        }
        if (saved) aside.delete()
        return saved
    }

    /** Not every system renames over an existing file. */
    private fun File.renameOver(to: File): Boolean = renameTo(to) || (exists() && to.delete() && renameTo(to))

    private fun File.holdsEntries() = !Files.isSymbolicLink(toPath()) && isDirectory && list()?.isEmpty() != true

    private fun flushFolderOf(target: File) {
        runCatching { FileChannel.open(target.absoluteFile.parentFile.toPath(), READ).use { it.force(true) } }
    }
}
