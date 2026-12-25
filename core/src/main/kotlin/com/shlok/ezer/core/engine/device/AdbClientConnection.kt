package com.shlok.ezer.core.engine.device

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * A standing adb connection with any number of streams on it. One thread reads and hands out the packets.
 *
 * A connection may be silent for hours, so nothing here ends it for that. [commandLimitMs] bounds only [Stream.readAll]
 * and [Stream.readText], which wait for the complete answer of a command.
 */
class AdbClientConnection internal constructor(
    private val socket: Socket,
    val banner: String,
    private val maxPayload: Int,
    private val checkSums: Boolean,
    private val commandLimitMs: Long,
) : Closeable {
    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()
    private val writing = Any()
    private val closed = AtomicBoolean(false)
    private val lastId = AtomicInteger(0)
    private val streams = ConcurrentHashMap<Int, Stream>()

    val isClosed: Boolean get() = closed.get()

    init {
        Thread(::readPackets, "ezer-adb").apply { isDaemon = true }.start()
    }

    /** Runs [command] without a terminal, so its bytes come as they are. */
    fun exec(command: String): Stream = open("exec:$command")

    fun open(destination: String): Stream {
        val stream = Stream(lastId.incrementAndGet())
        streams[stream.localId] = stream
        try {
            // After the entry above: a close in between must find the stream.
            if (closed.get()) throw IOException("the adb connection is closed")
            send(AdbWire.OPEN, stream.localId, 0, "$destination\u0000".toByteArray())
            stream.awaitOpen()
        } catch (e: IOException) {
            streams.remove(stream.localId)
            throw e
        }
        return stream
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        streams.values.forEach { it.end(End.Cut) }
        streams.clear()
    }

    private fun readPackets() {
        try {
            while (true) {
                val packet = AdbWire.read(input) ?: break
                if (checkSums) packet.checkSum()
                deliver(packet)
            }
        } catch (_: IOException) {
            // The streams learn it from close().
        } finally {
            close()
        }
    }

    private fun deliver(packet: AdbWire.Packet) {
        val stream = streams[packet.arg1]
        when (packet.command) {
            AdbWire.OKAY -> if (stream != null) stream.okay(packet.arg0) else if (packet.arg1 in 1..lastId.get()) refuse(packet)
            AdbWire.WRTE -> if (stream == null || !stream.take(packet.arg0, packet.payload)) refuse(packet)
            AdbWire.CLSE -> stream?.closedByPeer(packet.arg0)
        }
    }

    /** Tells the peer that nobody is here for its stream, otherwise it waits for ever. */
    private fun refuse(packet: AdbWire.Packet) = send(AdbWire.CLSE, packet.arg1, packet.arg0)

    private fun send(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) = synchronized(writing) {
        output.write(AdbWire.encode(command, arg0, arg1, payload))
        output.flush()
    }

    internal enum class End { ByPeer, ByUs, Cut }

    /** One service on the phone. Reads belong to one thread, writes to another or the same. */
    inner class Stream internal constructor(val localId: Int) : Closeable {
        private val changed = Object()
        private var remoteId = 0
        private var unanswered = 0
        private val arrived = ArrayDeque<ByteArray>()
        private var end: End? = null

        /** The next piece, waiting as long as it takes. Null when the phone closed the stream. */
        fun read(): ByteArray? = read(deadline = null)

        /**
         * All of the answer. Throws when it is not complete within [limitMs], also when the connection broke: half an
         * answer must not look like a whole one. A stream that is meant to stay open is read with [read] or [inputStream].
         */
        fun readAll(limitMs: Long = commandLimitMs): ByteArray {
            val deadline = System.nanoTime() + limitMs * 1_000_000L
            val all = ByteArrayOutputStream()
            while (true) all.write(read(deadline) ?: return all.toByteArray())
        }

        fun readText(limitMs: Long = commandLimitMs): String = readAll(limitMs).toString(Charsets.UTF_8)

        fun write(data: ByteArray) {
            for (from in data.indices step maxPayload) {
                synchronized(changed) {
                    if (end != null) throw IOException("the adb stream is closed")
                    unanswered++
                }
                send(AdbWire.WRTE, localId, remoteId, data.copyOfRange(from, minOf(from + maxPayload, data.size)))
                synchronized(changed) {
                    if (!await(after(commandLimitMs)) { unanswered == 0 || end != null }) throw IOException("the phone does not take the data")
                    if (unanswered > 0) throw IOException("the adb stream closed before it took the data")
                }
            }
        }

        val inputStream: InputStream = object : InputStream() {
            private var piece = ByteArray(0)
            private var at = 0

            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (at == piece.size) {
                    piece = this@Stream.read() ?: return -1
                    at = 0
                }
                val n = minOf(len, piece.size - at)
                piece.copyInto(b, off, at, at + n)
                at += n
                return n
            }

            override fun close() = this@Stream.close()
        }

        override fun close() {
            streams.remove(localId)
            val peer = synchronized(changed) { if (end == null) remoteId else 0 }
            end(End.ByUs)
            if (peer != 0) runCatching { send(AdbWire.CLSE, localId, peer) }
        }

        internal fun awaitOpen() = synchronized(changed) {
            if (!await(after(OPEN_LIMIT_MS)) { remoteId != 0 || end != null }) throw IOException("the phone does not open the service")
            if (remoteId == 0) throw IOException("the phone refused the service")
        }

        internal fun okay(from: Int) = change {
            if (remoteId == 0) remoteId = from else if (from == remoteId && unanswered > 0) unanswered--
        }

        /** False when the packet is not from the other end of this stream. */
        internal fun take(from: Int, data: ByteArray): Boolean = synchronized(changed) {
            if (end != null || remoteId == 0 || from != remoteId) return false
            arrived += data
            changed.notifyAll()
            true
        }

        internal fun closedByPeer(from: Int) {
            // A refused open comes without an id.
            if (synchronized(changed) { remoteId != 0 && from != 0 && from != remoteId }) return
            streams.remove(localId)
            end(End.ByPeer)
        }

        private fun read(deadline: Long?): ByteArray? {
            val piece = synchronized(changed) {
                if (!await(deadline) { arrived.isNotEmpty() || end != null }) throw IOException("no complete answer in time")
                arrived.removeFirstOrNull() ?: when (end) {
                    End.Cut -> throw IOException("the connection broke before the answer was complete")
                    else -> return null
                }
            }
            // Asking for more only now keeps the phone from sending faster than we read.
            if (synchronized(changed) { end == null }) runCatching { send(AdbWire.OKAY, localId, remoteId) }
            return piece
        }

        internal fun end(how: End) = change { if (end == null) end = how }

        private fun change(action: () -> Unit) = synchronized(changed) {
            action()
            changed.notifyAll()
        }

        /** Needs the lock on [changed]. No [deadline] waits without limit. */
        private fun await(deadline: Long?, done: () -> Boolean): Boolean {
            while (!done()) {
                if (deadline == null) {
                    changed.wait()
                    continue
                }
                val left = (deadline - System.nanoTime() + 999_999) / 1_000_000
                if (left <= 0) return false
                changed.wait(left)
            }
            return true
        }

        private fun after(ms: Long) = System.nanoTime() + ms * 1_000_000L
    }

    companion object {
        const val COMMAND_LIMIT_MS = 45_000L
        private const val OPEN_LIMIT_MS = 10_000L

        /** Connects and gets through adb's greeting. See [AdbGreeting] for what each failure means. */
        fun open(
            host: String,
            port: Int,
            tls: AdbTlsSocket,
            timeoutMs: Int = 10_000,
            offerKey: Boolean = false,
            authWaitMs: Int = 60_000,
            commandLimitMs: Long = COMMAND_LIMIT_MS,
        ): AdbClientConnection {
            val greeting = AdbGreeting(tls, timeoutMs, offerKey, authWaitMs).open(host, port)
            return AdbClientConnection(greeting.socket, greeting.banner, greeting.maxPayload, greeting.checkSums, commandLimitMs)
        }
    }
}
