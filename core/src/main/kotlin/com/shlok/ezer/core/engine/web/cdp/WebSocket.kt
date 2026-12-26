package com.shlok.ezer.core.engine.web.cdp

import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

class WebSocketException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The few pieces of HTTP that the DevTools of a WebView speak on their local socket. */
object Http {
    private const val MAX_LINE = 16 * 1024

    /** Null when the other side closed before a new line began. */
    fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (line.isEmpty()) null else throw EOFException("unexpected end of stream in header")
            if (b == '\n'.code) return line.removeSuffix("\r").toString()
            if (line.length >= MAX_LINE) throw IOException("header line too long")
            line.append(b.toChar())
        }
    }

    /** With names in lower case. */
    fun readHeaders(input: InputStream): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: throw EOFException("unexpected end of stream in headers")
            if (line.isEmpty()) return headers
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':', "").trim()
        }
    }

    /** At most [count] bytes; fewer when the stream ends before. */
    fun readUpTo(input: InputStream, count: Int): ByteArray = input.readNBytesCompat(count)

    fun readChunked(input: InputStream): ByteArray {
        val body = java.io.ByteArrayOutputStream()
        while (true) {
            val size = readLine(input)?.substringBefore(';')?.trim()?.toIntOrNull(16)?.takeIf { it >= 0 } ?: throw IOException("bad chunk size")
            if (size == 0) { readHeaders(input); return body.toByteArray() }
            val chunk = readUpTo(input, size)
            if (chunk.size < size) throw EOFException("HTTP chunk truncated")
            body.write(chunk)
            readLine(input)
        }
    }

    /** `InputStream.readNBytes` is missing on older Android. */
    private fun InputStream.readNBytesCompat(count: Int): ByteArray {
        val bytes = java.io.ByteArrayOutputStream(minOf(count, 64 * 1024))
        val part = ByteArray(minOf(count, 64 * 1024))
        while (bytes.size() < count) {
            val n = read(part, 0, minOf(part.size, count - bytes.size()))
            if (n < 0) break
            bytes.write(part, 0, n)
        }
        return bytes.toByteArray()
    }
}

/** The client side of a WebSocket (RFC 6455) on a stream that is open already. One thread reads, any thread may write. */
class WebSocketConnection private constructor(private val stream: CdpStream, input: InputStream, private val output: OutputStream, private val maxMessageBytes: Int) : Closeable {
    private val input = DataInputStream(input)
    private val writing = Any()
    @Volatile private var closeSent = false
    @Volatile private var aborted = false

    /** What the other side said when it closed. */
    @Volatile var closeCode: Int? = null
        private set
    @Volatile var closeReason: String = ""
        private set

    fun sendText(text: String) {
        val bytes = text.toByteArray()
        synchronized(writing) {
            if (closeSent) throw WebSocketException("websocket closing")
            write(TEXT, bytes)
        }
    }

    fun sendClose(code: Int = CLOSE_NORMAL, reason: String = ""): Unit = synchronized(writing) {
        if (closeSent) return
        closeSent = true
        val text = reason.toByteArray().let { if (it.size > CONTROL_BYTES - 2) ByteArray(0) else it }
        write(CLOSE, ByteBuffer.allocate(2 + text.size).putShort(code.toShort()).put(text).array())
    }

    /** The next message, or null when the other side has closed. */
    fun receive(): String? {
        val message = java.io.ByteArrayOutputStream()
        var isText = false
        var open = false
        while (true) {
            val first = try { input.read() } catch (e: IOException) { if (aborted) return null else throw e }
            if (first < 0) return if (closeCode != null || closeSent || aborted) null else throw WebSocketException("connection dropped")
            val kind = first and 0x0F
            val last = first and 0x80 != 0
            if (first and 0x70 != 0) broken("reserved bits set")
            val length = length()
            if (kind >= CLOSE) {
                if (!last || length > CONTROL_BYTES) broken("bad control frame")
                val payload = payload(length.toInt())
                when (kind) {
                    PING -> synchronized(writing) { if (!closeSent) write(PONG, payload) }
                    PONG -> Unit
                    CLOSE -> { closed(payload); return null }
                    else -> broken("bad control frame")
                }
                continue
            }
            when (kind) {
                CONTINUATION -> if (!open) broken("unexpected continuation")
                TEXT, BINARY -> { if (open) broken("new message inside fragmented message"); isText = kind == TEXT; open = true }
                else -> broken("unknown frame")
            }
            if (length > maxMessageBytes - message.size()) {
                runCatching { sendClose(CLOSE_TOO_BIG) }
                throw WebSocketException("message larger than $maxMessageBytes bytes")
            }
            message.write(payload(length.toInt()))
            if (!last) continue
            open = false
            if (isText) return message.toString("UTF-8")
            message.reset()
        }
    }

    private fun length(): Long {
        val second = input.readUnsignedByte()
        if (second and 0x80 != 0) broken("server frame is masked")
        return when (val short = second and 0x7F) {
            126 -> input.readUnsignedShort().toLong()
            127 -> input.readLong().also { if (it < 0) broken("bad frame length") }
            else -> short.toLong()
        }
    }

    private fun payload(size: Int): ByteArray = Http.readUpTo(input, size).also { if (it.size < size) throw WebSocketException("connection dropped") }

    private fun closed(payload: ByteArray) {
        closeReason = if (payload.size > 2) String(payload, 2, payload.size - 2) else ""
        closeCode = if (payload.size >= 2) ByteBuffer.wrap(payload).short.toInt() and 0xFFFF else CLOSE_NO_STATUS
        runCatching { sendClose() }
    }

    private fun broken(why: String): Nothing {
        runCatching { sendClose(CLOSE_PROTOCOL_ERROR) }
        throw WebSocketException(why)
    }

    /** Every frame of a client is masked with four random bytes. Only called with the lock. */
    private fun write(kind: Int, payload: ByteArray) {
        val n = payload.size
        val frame = ByteBuffer.allocate(14 + n).put((0x80 or kind).toByte())
        when {
            n < 126 -> frame.put((0x80 or n).toByte())
            n <= 0xFFFF -> frame.put((0x80 or 126).toByte()).putShort(n.toShort())
            else -> frame.put((0x80 or 127).toByte()).putLong(n.toLong())
        }
        val mask = ByteArray(4).also(RANDOM::nextBytes)
        frame.put(mask)
        val start = frame.position()
        val bytes = frame.array()
        for (i in 0 until n) bytes[start + i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        output.write(bytes, 0, start + n)
        output.flush()
    }

    /** Ends the connection at once, also one that hangs in reading or writing. */
    fun abort() {
        aborted = true
        runCatching { stream.close() }
    }

    override fun close() = abort()

    companion object {
        const val DEFAULT_MAX_MESSAGE_BYTES: Int = 64 * 1024 * 1024
        const val CLOSE_NORMAL: Int = 1000
        const val CLOSE_PROTOCOL_ERROR: Int = 1002
        const val CLOSE_NO_STATUS: Int = 1005
        const val CLOSE_TOO_BIG: Int = 1009
        private const val CONTROL_BYTES = 125
        private const val CONTINUATION = 0
        private const val TEXT = 1
        private const val BINARY = 2
        private const val CLOSE = 8
        private const val PING = 9
        private const val PONG = 10
        private val RANDOM = SecureRandom()

        /** What a real WebSocket server answers to [key]. */
        fun acceptFor(key: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))

        fun connect(stream: CdpStream, path: String, host: String = "localhost", maxMessageBytes: Int = DEFAULT_MAX_MESSAGE_BYTES): WebSocketConnection {
            val key = Base64.getEncoder().encodeToString(ByteArray(16).also(RANDOM::nextBytes))
            val output = stream.output
            output.write(
                ("GET $path HTTP/1.1\r\nHost: $host\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray(),
            )
            output.flush()
            val input = stream.input
            val status = Http.readLine(input) ?: throw WebSocketException("no handshake response")
            if (status.split(' ').getOrNull(1) != "101") throw WebSocketException("handshake refused: $status")
            val headers = Http.readHeaders(input)
            val upgrades = headers["upgrade"].equals("websocket", true) && headers["connection"].orEmpty().split(',').any { it.trim().equals("upgrade", true) }
            if (!upgrades) throw WebSocketException("handshake missing upgrade headers")
            if (headers["sec-websocket-accept"] != acceptFor(key)) throw WebSocketException("bad Sec-WebSocket-Accept")
            if (!headers["sec-websocket-extensions"].isNullOrEmpty()) throw WebSocketException("unexpected websocket extension")
            return WebSocketConnection(stream, input.buffered(), output, maxMessageBytes)
        }
    }
}
