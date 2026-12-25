package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdStat
import com.shlok.ezer.core.workspace.OpenFd
import com.shlok.ezer.core.workspace.OpenHow
import java.io.Closeable
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel

/**
 * An open file that passed all checks. Everything goes through its handle, so a path swapped later changes nothing.
 * The streams do not close the file, the caller closes this object.
 */
class CheckedFile private constructor(
    private val folder: CheckedFolder,
    private val fd: OpenFd,
    val name: String,
    /** The file as it was when it was opened, after emptying it. */
    val stat: FdStat,
) : Closeable {
    val size: Long get() = stat.size

    fun channel(): FileChannel = fd.channel()

    fun currentSize(): Long = channel().size()

    fun input(): InputStream = object : FilterInputStream(Channels.newInputStream(channel())) {
        override fun close() = Unit
    }

    fun output(): OutputStream = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) = writeAll(ByteBuffer.wrap(b, off, len))
    }

    /** Up to [len] bytes from [offset] on, fewer at the end of the file. */
    fun read(offset: Long, len: Int): ByteArray {
        require(offset >= 0 && len >= 0) { "offset and len must not be negative" }
        val there = (currentSize() - offset).coerceIn(0, len.toLong()).toInt()
        val into = ByteBuffer.allocate(there)
        while (into.hasRemaining()) if (channel().read(into, offset + into.position()) < 0) break
        return into.array().copyOf(into.position())
    }

    fun write(bytes: ByteArray) = writeAll(ByteBuffer.wrap(bytes))

    private fun writeAll(from: ByteBuffer) {
        while (from.hasRemaining()) channel().write(from)
    }

    /** Removes the name while it still means this file. To be called before [close]. */
    fun delete() = folder.removeOwn(name, stat)

    /** Puts this complete file in the place of [target] in the same folder, in one step. */
    internal fun moveOver(target: String, mode: Int) {
        folder.sys.chmod(fd, mode)
        channel().force(true)
        folder.sys.rename(folder.fd, name, target)
        folder.flush()
    }

    override fun close() {
        runCatching { fd.close() }
        folder.close()
    }

    internal companion object {
        /** Opens [name] in [folder]. The folder belongs to the result; when this fails, the caller still has it. */
        fun open(folder: CheckedFolder, name: String, how: OpenHow): CheckedFile {
            folder.place()
            val fd = Refusals.onFile { folder.sys.openFile(folder.fd, name, how) }
            return fd.orClose {
                val stat = stat()
                try {
                    verify(folder, fd, name, stat)
                } catch (e: Throwable) {
                    if (how == OpenHow.CREATE_NEW) runCatching { folder.removeOwn(name, stat) }
                    throw e
                }
                if (how != OpenHow.WRITE) return@orClose CheckedFile(folder, fd, name, stat)
                truncate(0)
                CheckedFile(folder, fd, name, stat.copy(size = 0))
            }
        }

        private fun verify(folder: CheckedFolder, fd: OpenFd, name: String, stat: FdStat) {
            if (fd.realPath() != "${folder.place()}/$name") throw Refusals.outside()
            if (stat.kind != FdStat.Kind.FILE) throw Refusals.notAFile()
            if (stat.nlink != 1L) throw Refusals.hardLinked()
        }
    }
}
