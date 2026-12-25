package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException

/** ADB 24-byte wire framing. */
object AdbWire {
    const val CMD_SYNC = 0x434e5953
    const val CMD_CNXN = 0x4e584e43
    const val CMD_OPEN = 0x4e45504f
    const val CMD_OKAY = 0x59414b4f
    const val CMD_CLSE = 0x45534c43
    const val CMD_WRTE = 0x45545257
    const val CMD_AUTH = 0x48545541
    const val CMD_STLS = 0x534c5453

    const val VERSION = 0x01000001
    const val STLS_VERSION = 0x01000000
    const val MAX_PAYLOAD = 1_048_576
    const val FALLBACK_PAYLOAD = 4_096

    data class Packet(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    fun packet(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val buf = ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(command); buf.putInt(arg0); buf.putInt(arg1)
        buf.putInt(payload.size); buf.putInt(checksum(payload)); buf.putInt(command xor -1)
        buf.put(payload)
        return buf.array()
    }

    fun readHeader(inp: InputStream): Packet? = readPacket(inp, verifyChecksum = false)

    fun readPacket(inp: InputStream, verifyChecksum: Boolean): Packet? {
        val hdr = ByteArray(24)
        var off = 0
        while (off < 24) {
            val n = inp.read(hdr, off, 24 - off)
            if (n < 0) return if (off == 0) null else throw EOFException("Truncated ADB header")
            off += n
        }
        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.getInt(); val arg0 = bb.getInt(); val arg1 = bb.getInt()
        val len = bb.getInt(); val cksum = bb.getInt(); val magic = bb.getInt()
        if (magic != (cmd xor -1)) throw IOException("Invalid ADB magic")
        if (len < 0 || len > MAX_PAYLOAD) throw IOException("Invalid ADB payload length: $len")
        val data = ByteArray(len)
        var dOff = 0
        while (dOff < len) {
            val n = inp.read(data, dOff, len - dOff)
            if (n < 0) throw EOFException("Truncated ADB payload")
            dOff += n
        }
        if (verifyChecksum && checksum(data) != cksum) throw IOException("ADB checksum mismatch")
        return Packet(cmd, arg0, arg1, data)
    }

    fun checksum(data: ByteArray): Int {
        var sum = 0
        for (b in data) sum += (b.toInt() and 0xFF)
        return sum
    }
}

/**
 * Connected ADB client over TLS 1.3 or plain TCP, supporting multiplexed streams (`exec`, `open`).
 * Fixes Bug A (non-ADB hello errors become `PROTOCOL`) and Bug F (configurable `readTimeoutMs`).
 */
class AdbClientConnection private constructor(
    private val socket: Socket,
    private val inp: InputStream,
    private val out: OutputStream,
    val banner: String,
    private val maxPayload: Int,
    private val verifyChecksum: Boolean,
    private val defaultCommandTimeoutMs: Long = 45_000L,
) : Closeable {

    private val closed = AtomicBoolean(false)
    private val nextId = AtomicInteger(1)
    private val streams = ConcurrentHashMap<Int, Stream>()
    private val writeLock = Any()

    val isClosed: Boolean get() = closed.get()

    private val readerThread = Thread({
        try {
            while (!closed.get()) {
                val pkt = AdbWire.readPacket(inp, verifyChecksum) ?: break
                when (pkt.command) {
                    AdbWire.CMD_WRTE -> {
                        val s = streams[pkt.arg1]
                        if (s != null) {
                            s.enqueue(pkt.payload)
                            sendPacket(AdbWire.CMD_OKAY, s.localId, pkt.arg0)
                        }
                    }
                    AdbWire.CMD_OKAY -> streams[pkt.arg1]?.onOkay(pkt.arg0)
                    AdbWire.CMD_CLSE -> streams.remove(pkt.arg1)?.onRemoteClose()
                }
            }
        } catch (_: Throwable) {
            // Connection closed or timed out.
        } finally {
            close()
        }
    }, "ezer-adb-reader").apply { isDaemon = true; start() }

    fun exec(command: String): Stream = open("exec:$command")

    fun open(destination: String): Stream {
        if (closed.get()) throw IOException("ADB connection closed")
        val id = nextId.getAndIncrement()
        val stream = Stream(id)
        streams[id] = stream
        sendPacket(AdbWire.CMD_OPEN, id, 0, (destination + "\u0000").toByteArray(StandardCharsets.UTF_8))
        stream.awaitOpen(10_000L)
        return stream
    }

    private fun sendPacket(cmd: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) {
        synchronized(writeLock) {
            if (closed.get()) throw IOException("ADB connection closed")
            out.write(AdbWire.packet(cmd, arg0, arg1, payload))
            out.flush()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        streams.values.forEach { it.onRemoteClose() }
        streams.clear()
        try { socket.close() } catch (_: Exception) {}
    }

    inner class Stream(val localId: Int) : Closeable {
        @Volatile private var remoteId: Int = 0
        private val openLatch = CountDownLatch(1)
        private val okayQueue = LinkedBlockingQueue<Boolean>()
        private val chunks = LinkedBlockingQueue<ByteArray>()
        private val streamClosed = AtomicBoolean(false)
        private val eofSentinel = ByteArray(0)

        internal fun onOkay(rId: Int) {
            if (remoteId == 0) {
                remoteId = rId
                openLatch.countDown()
            } else {
                okayQueue.offer(true)
            }
        }

        internal fun enqueue(data: ByteArray) {
            if (!streamClosed.get() && data.isNotEmpty()) chunks.offer(data)
        }

        internal fun onRemoteClose() {
            if (streamClosed.compareAndSet(false, true)) {
                openLatch.countDown()
                okayQueue.offer(false)
                chunks.offer(eofSentinel)
            }
        }

        internal fun awaitOpen(timeoutMs: Long) {
            if (!openLatch.await(timeoutMs, TimeUnit.MILLISECONDS) || remoteId == 0) {
                streams.remove(localId)
                throw IOException("ADB stream open failed")
            }
        }

        fun read(timeoutMs: Long = defaultCommandTimeoutMs): ByteArray? {
            val next = if (timeoutMs > 0) {
                chunks.poll(timeoutMs, TimeUnit.MILLISECONDS)
                    ?: throw IOException("ADB command answer timed out after ${timeoutMs}ms")
            } else {
                chunks.take()
            }
            if (next === eofSentinel) {
                chunks.offer(eofSentinel)
                return null
            }
            return next
        }

        fun readAll(timeoutMs: Long = defaultCommandTimeoutMs): ByteArray {
            val baos = ByteArrayOutputStream()
            val deadline = if (timeoutMs > 0) System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs) else 0L
            while (true) {
                val remainingMs = if (timeoutMs > 0) {
                    val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                    if (left <= 0L) throw IOException("ADB command answer timed out after ${timeoutMs}ms")
                    left
                } else {
                    0L
                }
                val c = read(remainingMs) ?: break
                baos.write(c)
            }
            return baos.toByteArray()
        }

        fun readText(timeoutMs: Long = defaultCommandTimeoutMs): String = String(readAll(timeoutMs), StandardCharsets.UTF_8)

        fun write(data: ByteArray) {
            var offset = 0
            while (offset < data.size) {
                val end = minOf(offset + maxPayload, data.size)
                sendPacket(AdbWire.CMD_WRTE, localId, remoteId, data.copyOfRange(offset, end))
                val ack = okayQueue.poll(10_000L, TimeUnit.MILLISECONDS)
                if (ack != true) throw IOException("ADB write not acknowledged")
                offset = end
            }
        }

        val inputStream: InputStream = object : InputStream() {
            private var cur: ByteArray? = null
            private var pos = 0

            override fun read(): Int {
                val b = ByteArray(1)
                val n = read(b, 0, 1)
                return if (n < 0) -1 else b[0].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (cur == null || pos >= cur!!.size) {
                    val next = this@Stream.read() ?: return -1
                    cur = next
                    pos = 0
                }
                val c = cur!!
                val n = minOf(len, c.size - pos)
                System.arraycopy(c, pos, b, off, n)
                pos += n
                return n
            }
        }

        override fun close() {
            if (streamClosed.compareAndSet(false, true)) {
                chunks.offer(eofSentinel)
                if (remoteId != 0) try { sendPacket(AdbWire.CMD_CLSE, localId, remoteId) } catch (_: Exception) {}
                streams.remove(localId)
            }
        }
    }

    companion object {
        fun open(
            host: String,
            port: Int,
            tls: AdbTlsSocket,
            timeoutMs: Int = 10_000,
            offerKey: Boolean = false,
            authWaitMs: Int = 60_000,
            commandTimeoutMs: Long = 45_000L,
        ): AdbClientConnection {
            if (!AdbHostCheck.isOwnAddress(host)) {
                throw AdbConnectionException(AdbConnectionException.Reason.NOT_LOCAL, "Refusing non-local ADB host: $host")
            }
            val addr = InetSocketAddress(
                AdbHostCheck.parseLiteral(host) ?: throw AdbConnectionException(AdbConnectionException.Reason.NOT_LOCAL, "Invalid host"),
                port,
            )
            var sock = Socket()
            try {
                sock.connect(addr, timeoutMs)
                sock.soTimeout = timeoutMs
                var inp = sock.getInputStream()
                var out = sock.getOutputStream()

                out.write(AdbWire.packet(AdbWire.CMD_CNXN, AdbWire.VERSION, AdbWire.MAX_PAYLOAD, "host::".toByteArray()))
                out.flush()

                // Bug A fix: wrap any non-ADB IOException during hello as PROTOCOL so port search continues.
                var pkt = try {
                    AdbWire.readPacket(inp, verifyChecksum = false)
                        ?: throw AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "Empty response during ADB hello")
                } catch (e: AdbConnectionException) {
                    throw e
                } catch (e: IOException) {
                    throw AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "Invalid ADB hello response", e)
                }

                if (pkt.command == AdbWire.CMD_STLS) {
                    out.write(AdbWire.packet(AdbWire.CMD_STLS, AdbWire.STLS_VERSION, 0))
                    out.flush()
                    val ssl = try {
                        tls.wrap(sock, addr, client = true)
                    } catch (e: IOException) {
                        throw AdbConnectionException(AdbConnectionException.Reason.TLS_FAILED, "ADB TLS handshake failed", e)
                    }
                    sock = ssl
                    inp = ssl.inputStream
                    out = ssl.outputStream
                    pkt = try {
                        AdbWire.readPacket(inp, verifyChecksum = false)
                            ?: throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "Peer closed TLS connection")
                    } catch (e: SSLException) {
                        throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "Peer rejected TLS certificate", e)
                    } catch (e: IOException) {
                        throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "TLS read failed", e)
                    }
                } else if (pkt.command == AdbWire.CMD_AUTH && offerKey) {
                    sock.soTimeout = authWaitMs
                    out.write(AdbWire.packet(AdbWire.CMD_AUTH, 3, 0, (tls.identity.adbPublicKey + "\u0000").toByteArray()))
                    out.flush()
                    pkt = AdbWire.readPacket(inp, verifyChecksum = false)
                        ?: throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "ADB key not accepted")
                }

                if (pkt.command != AdbWire.CMD_CNXN) {
                    throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "Unexpected ADB command: 0x${pkt.command.toString(16)}")
                }

                // Remove socket timeout after connecting so a quiet healthy connection stays open.
                sock.soTimeout = 0
                val peerVersion = pkt.arg0
                val maxPayload = if (pkt.arg1 in 1..AdbWire.MAX_PAYLOAD) pkt.arg1 else AdbWire.FALLBACK_PAYLOAD
                val banner = String(pkt.payload, StandardCharsets.UTF_8)
                return AdbClientConnection(sock, inp, out, banner, maxPayload, verifyChecksum = peerVersion < AdbWire.VERSION, defaultCommandTimeoutMs = commandTimeoutMs)
            } catch (e: AdbConnectionException) {
                try { sock.close() } catch (_: Exception) {}
                throw e
            } catch (t: Throwable) {
                try { sock.close() } catch (_: Exception) {}
                throw AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "ADB connect failed", t)
            }
        }
    }
}
