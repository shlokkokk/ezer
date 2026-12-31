package com.shlok.ezer.core.engine.channels

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Minimal raw-socket HTTP/1.1 fake server for testing real keep-alive,
 * mid-body drops (F2), close-after-request-body (F1), slow answers, and request recording.
 */
class FakeChannelServer(
    private val handler: (req: RecordedRequest, rawOut: OutputStream, connIndex: Int) -> FakeAction,
) : Closeable {
    data class RecordedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    sealed interface FakeAction {
        data class Respond(
            val code: Int,
            val body: String,
            val contentType: String = "application/json",
            val headers: Map<String, String> = emptyMap(),
            val delayMs: Long = 0L,
            val keepAlive: Boolean = true,
        ) : FakeAction

        data class RespondBytes(
            val code: Int,
            val body: ByteArray,
            val contentType: String = "application/octet-stream",
            val declaredLength: Long? = null,
            val keepAlive: Boolean = false,
        ) : FakeAction

        /** Reads the full request, waits optionally, then slams the socket shut with no response (tests F1). */
        data class DropAfterRequest(val delayMs: Long = 0L) : FakeAction

        /** Sends HTTP 200 headers promising a larger body, writes a partial chunk, then closes (tests F2). */
        data class DropMidBody(
            val declaredLength: Int = 500,
            val partialBody: String = "{\"ok\":true,\"res",
            val delayBeforeDropMs: Long = 50L,
        ) : FakeAction
    }

    val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val closed = AtomicBoolean(false)
    val port: Int get() = socket.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    private val acceptThread = thread(start = true, isDaemon = true, name = "fake-channel-accept") {
        var connIdx = 0
        while (!closed.get()) {
            val client = try {
                socket.accept()
            } catch (_: SocketException) {
                break
            }
            val idx = connIdx++
            thread(start = true, isDaemon = true, name = "fake-channel-conn-$idx") {
                handleConnection(client, idx)
            }
        }
    }

    private fun handleConnection(client: Socket, connIdx: Int) {
        client.use { s ->
            s.soTimeout = 10_000
            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()
            while (!closed.get() && !s.isClosed) {
                val req = try {
                    readRequest(input) ?: break
                } catch (_: Exception) {
                    break
                }
                requests += req
                when (val action = handler(req, output, connIdx)) {
                    is FakeAction.DropAfterRequest -> {
                        if (action.delayMs > 0) Thread.sleep(action.delayMs)
                        s.close()
                        break
                    }
                    is FakeAction.DropMidBody -> {
                        val header = buildString {
                            append("HTTP/1.1 200 OK\r\n")
                            append("Content-Type: application/json\r\n")
                            append("Content-Length: ${action.declaredLength}\r\n")
                            append("Connection: close\r\n\r\n")
                            append(action.partialBody)
                        }
                        output.write(header.toByteArray(Charsets.UTF_8))
                        output.flush()
                        if (action.delayBeforeDropMs > 0) Thread.sleep(action.delayBeforeDropMs)
                        s.close()
                        break
                    }
                    is FakeAction.Respond -> {
                        if (action.delayMs > 0) Thread.sleep(action.delayMs)
                        val bodyBytes = action.body.toByteArray(Charsets.UTF_8)
                        val conn = if (action.keepAlive) "keep-alive" else "close"
                        val head = buildString {
                            append("HTTP/1.1 ${action.code} Status\r\n")
                            append("Content-Type: ${action.contentType}\r\n")
                            append("Content-Length: ${bodyBytes.size}\r\n")
                            append("Connection: $conn\r\n")
                            for ((k, v) in action.headers) append("$k: $v\r\n")
                            append("\r\n")
                        }
                        output.write(head.toByteArray(Charsets.UTF_8))
                        output.write(bodyBytes)
                        output.flush()
                        if (!action.keepAlive) break
                    }
                    is FakeAction.RespondBytes -> {
                        val len = action.declaredLength ?: action.body.size.toLong()
                        val conn = if (action.keepAlive) "keep-alive" else "close"
                        val head = buildString {
                            append("HTTP/1.1 ${action.code} Status\r\n")
                            append("Content-Type: ${action.contentType}\r\n")
                            append("Content-Length: $len\r\n")
                            append("Connection: $conn\r\n\r\n")
                        }
                        output.write(head.toByteArray(Charsets.UTF_8))
                        output.write(action.body)
                        output.flush()
                        if (!action.keepAlive) break
                    }
                }
            }
        }
    }

    private fun readRequest(input: BufferedInputStream): RecordedRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isEmpty()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0]
        val path = parts[1]
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }
        val body = when {
            headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true -> readChunked(input)
            else -> {
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len <= 0) "" else {
                    val buf = ByteArray(len)
                    var read = 0
                    while (read < len) {
                        val n = input.read(buf, read, len - read)
                        if (n < 0) break
                        read += n
                    }
                    String(buf, 0, read, Charsets.UTF_8)
                }
            }
        }
        return RecordedRequest(method, path, headers, body)
    }

    private fun readChunked(input: BufferedInputStream): String {
        val out = StringBuilder()
        while (true) {
            val sizeLine = readLine(input) ?: break
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (size == 0) {
                readLine(input)
                break
            }
            val buf = ByteArray(size)
            var read = 0
            while (read < size) {
                val n = input.read(buf, read, size - read)
                if (n < 0) break
                read += n
            }
            out.append(String(buf, 0, read, Charsets.UTF_8))
            readLine(input)
        }
        return out.toString()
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
            try { socket.close() } catch (_: Exception) {}
        }
    }
}
