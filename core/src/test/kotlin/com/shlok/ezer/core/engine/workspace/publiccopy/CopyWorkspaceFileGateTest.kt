package com.shlok.ezer.core.engine.workspace.publiccopy
import com.shlok.ezer.core.engine.workspace.*
import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.OpenFd
import com.shlok.ezer.core.workspace.OpenHow
import com.shlok.ezer.core.workspace.SandboxError

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.ReadableByteChannel
import java.nio.channels.WritableByteChannel
import java.nio.file.Files

class WorkspaceFileGateTest : WorkspaceFileGateContract() {
    override val sys: FdSys = JvmFdSys
    override fun tempDir(): File = Files.createTempDirectory("gate").toFile()

    @Test fun replaceFlushesTheWholeFileBeforeItTakesTheName() {
        val steps = mutableListOf<String>()
        FileGate(Watched { steps += "flush $it" }.also { it.onRename = { steps += "rename" } }).replace(ws, "a.txt", "hello".toByteArray())
        assertEquals(listOf("flush 5", "rename"), steps)
        assertEquals("hello", File(ws, "a.txt").readText())
    }

    @Test fun aFailedFlushKeepsTheOldFile() {
        File(ws, "a.txt").writeText("original")
        assertThrows(IOException::class.java) {
            FileGate(Watched { throw IOException("disk gone") }).replace(ws, "a.txt", "new".toByteArray())
        }
        assertEquals("original", File(ws, "a.txt").readText())
        assertEquals(listOf("a.txt"), ws.list()!!.toList())
    }

    /** Reports each flush of an open file, with its size at that moment, and each rename. */
    private class Watched(private val onFlush: (Long) -> Unit) : FdSys by JvmFdSys {
        var onRename: () -> Unit = {}

        private inner class Fd(val real: OpenFd) : OpenFd by real {
            override fun channel(): FileChannel = Channel(real.channel(), onFlush)
        }

        override fun openFile(dir: OpenFd, name: String, how: OpenHow): OpenFd = Fd(JvmFdSys.openFile(dir, name, how))
        override fun chmod(fd: OpenFd, mode: Int) = JvmFdSys.chmod((fd as? Fd)?.real ?: fd, mode)
        override fun rename(dir: OpenFd, from: String, to: String) { onRename(); JvmFdSys.rename(dir, from, to) }
    }

    private class Channel(private val ch: FileChannel, private val onFlush: (Long) -> Unit) : FileChannel() {
        override fun force(metaData: Boolean) { onFlush(ch.size()); ch.force(metaData) }
        override fun read(dst: ByteBuffer) = ch.read(dst)
        override fun read(dsts: Array<ByteBuffer>, offset: Int, length: Int) = ch.read(dsts, offset, length)
        override fun read(dst: ByteBuffer, position: Long) = ch.read(dst, position)
        override fun write(src: ByteBuffer) = ch.write(src)
        override fun write(srcs: Array<ByteBuffer>, offset: Int, length: Int) = ch.write(srcs, offset, length)
        override fun write(src: ByteBuffer, position: Long) = ch.write(src, position)
        override fun position() = ch.position()
        override fun position(newPosition: Long) = apply { ch.position(newPosition) }
        override fun size() = ch.size()
        override fun truncate(size: Long) = apply { ch.truncate(size) }
        override fun transferTo(position: Long, count: Long, target: WritableByteChannel) = ch.transferTo(position, count, target)
        override fun transferFrom(src: ReadableByteChannel, position: Long, count: Long) = ch.transferFrom(src, position, count)
        override fun map(mode: MapMode, position: Long, size: Long) = ch.map(mode, position, size)
        override fun lock(position: Long, size: Long, shared: Boolean) = ch.lock(position, size, shared)
        override fun tryLock(position: Long, size: Long, shared: Boolean) = ch.tryLock(position, size, shared)
        override fun implCloseChannel() = ch.close()
    }
}
