package com.shlok.ezer.core.engine.channels

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Minimal RFC 6455 WebSocket fake server for testing DiscordGateway and SlackSocket.
 * Supports text frames, close frames with status codes, and abrupt socket cuts.
 */
class FakeWebSocketServer(
    private val onClient: (session: Session, connIndex: Int) -> Unit,
) : Closeable {

    class Session(
        private val socket: Socket,
        private val input: BufferedInputStream,
        private val output: OutputStream,
    ) : Closeable {
        private val writeLock = Any()
        val received = CopyOnWriteArrayList<String>()

        fun readText(): String? {
            while (!socket.isClosed) {
                val frame = readFrame() ?: return null
                val opcode = frame.first
                val payload = frame.second
                when (opcode) {
                    0x1 -> {
                        val txt = String(payload, Charsets.UTF_8)
                        received += txt
                        return txt
                    }
                    0x8 -> {
                        val code = if (payload.size >= 2) ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF) else 1000
                        sendClose(code)
                        return null
                    }
                    0x9 -> sendFrame(0xA, payload) // pong
                    0xA -> continue
                    else -> continue
                }
            }
            return null
        }

        fun sendText(text: String) {
            sendFrame(0x1, text.toByteArray(Charsets.UTF_8))
        }

        fun sendClose(code: Int = 1000, reason: String = "") {
            val reasonBytes = reason.toByteArray(Charsets.UTF_8)
            val payload = ByteArray(2 + reasonBytes.size)
            payload[0] = ((code shr 8) and 0xFF).toByte()
            payload[1] = (code and 0xFF).toByte()
            System.arraycopy(reasonBytes, 0, payload, 2, reasonBytes.size)
            try {
                sendFrame(0x8, payload)
            } catch (_: Exception) {
            }
            try { socket.close() } catch (_: Exception) {}
        }

        fun cut() {
            try { socket.close() } catch (_: Exception) {}
        }

        private fun sendFrame(opcode: Int, payload: ByteArray) = synchronized(writeLock) {
            output.write(0x80 or (opcode and 0x0F))
            val len = payload.size
            when {
                len < 126 -> output.write(len)
                len <= 65535 -> {
                    output.write(126)
                    output.write((len shr 8) and 0xFF)
                    output.write(len and 0xFF)
                }
                else -> {
                    output.write(127)
                    for (i in 7 downTo 0) output.write(((len.toLong() shr (i * 8)) and 0xFF).toInt())
                }
            }
            output.write(payload)
            output.flush()
        }

        private fun readFrame(): Pair<Int, ByteArray>? {
            val b0 = input.read()
            if (b0 < 0) return null
            val b1 = input.read()
            if (b1 < 0) return null
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                val hi = input.read()
                val lo = input.read()
                if (hi < 0 || lo < 0) return null
                len = ((hi shl 8) or lo).toLong()
            } else if (len == 127L) {
                len = 0L
                for (i in 0 until 8) {
                    val b = input.read()
                    if (b < 0) return null
                    len = (len shl 8) or b.toLong()
                }
            }
            val mask = if (masked) readFully(4) ?: return null else null
            val payload = readFully(len.toInt()) ?: return null
            if (mask != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
            }
            return opcode to payload
        }

        private fun readFully(n: Int): ByteArray? {
            if (n == 0) return ByteArray(0)
            val buf = ByteArray(n)
            var pos = 0
            while (pos < n) {
                val r = input.read(buf, pos, n - pos)
                if (r < 0) return null
                pos += r
            }
            return buf
        }

        override fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private val server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    private val closed = AtomicBoolean(false)
    val port: Int get() = server.localPort
    val wsUrl: String get() = "ws://127.0.0.1:$port"

    init {
        thread(start = true, isDaemon = true, name = "fake-ws-accept") {
            var idx = 0
            while (!closed.get()) {
                val client = try {
                    server.accept()
                } catch (_: SocketException) {
                    break
                }
                val connIdx = idx++
                thread(start = true, isDaemon = true, name = "fake-ws-conn-$connIdx") {
                    client.use { s ->
                        s.soTimeout = 10_000
                        val input = BufferedInputStream(s.getInputStream())
                        val output = s.getOutputStream()
                        val key = performHandshake(input, output) ?: return@use
                        val session = Session(s, input, output)
                        session.use { onClient(it, connIdx) }
                    }
                }
            }
        }
    }

    private fun performHandshake(input: BufferedInputStream, output: OutputStream): String? {
        val headers = LinkedHashMap<String, String>()
        val reqLine = readLine(input) ?: return null
        if (reqLine.isEmpty()) return null
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }
        val key = headers["sec-websocket-key"] ?: return null
        val sha = MessageDigest.getInstance("SHA-1")
            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.UTF_8))
        val accept = Base64.getEncoder().encodeToString(sha)
        val resp = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: $accept\r\n\r\n")
        }
        output.write(resp.toByteArray(Charsets.UTF_8))
        output.flush()
        return key
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.setLength(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try { server.close() } catch (_: Exception) {}
        }
    }
}
