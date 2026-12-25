package com.shlok.ezer.core.engine.workspace

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.ReadableByteChannel
import java.nio.channels.WritableByteChannel

/** A disk that is full in the middle of a write or fails at the flush. [flushed] hears the size at each flush. */
internal class FailingChannel(
    private val real: FileChannel, private val failing: String, private val message: String, private val flushed: (Long) -> Unit = {},
) : FileChannel() {
    override fun write(src: ByteBuffer): Int {
        if (failing != "write") return real.write(src)
        real.write(ByteBuffer.wrap(byteArrayOf(src.get())))
        throw IOException(message)
    }
    override fun force(metaData: Boolean) {
        if (failing == "force") throw IOException(message)
        flushed(real.size())
        real.force(metaData)
    }
    override fun read(dst: ByteBuffer) = real.read(dst)
    override fun read(dsts: Array<ByteBuffer>, offset: Int, length: Int) = real.read(dsts, offset, length)
    override fun read(dst: ByteBuffer, position: Long) = real.read(dst, position)
    override fun write(srcs: Array<ByteBuffer>, offset: Int, length: Int) = real.write(srcs, offset, length)
    override fun write(src: ByteBuffer, position: Long) = real.write(src, position)
    override fun position() = real.position()
    override fun position(newPosition: Long) = apply { real.position(newPosition) }
    override fun size() = real.size()
    override fun truncate(size: Long) = apply { real.truncate(size) }
    override fun transferTo(position: Long, count: Long, target: WritableByteChannel) = real.transferTo(position, count, target)
    override fun transferFrom(src: ReadableByteChannel, position: Long, count: Long) = real.transferFrom(src, position, count)
    override fun map(mode: MapMode, position: Long, size: Long) = real.map(mode, position, size)
    override fun lock(position: Long, size: Long, shared: Boolean) = real.lock(position, size, shared)
    override fun tryLock(position: Long, size: Long, shared: Boolean) = real.tryLock(position, size, shared)
    override fun implCloseChannel() = real.close()
}
