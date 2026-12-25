package com.shlok.ezer.core.engine.mcpclient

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

/** Local raw-socket HTTP/1.1 fake server for testing MCP HTTP, SSE, and OAuth flows. */
class FakeMcpServer(
    private val handler: (req: Req, rawOut: OutputStream, connIndex: Int) -> Action,
) : Closeable {

    data class Req(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    sealed interface Action {
        data class Respond(
            val code: Int,
            val body: String,
            val contentType: String = "application/json",
            val headers: Map<String, String> = emptyMap(),
            val delayMs: Long = 0L,
            val keepAlive: Boolean = true,
        ) : Action

        /** Sends HTTP 200 text/event-stream with [eventData] and keeps the socket open without closing. */
        data class SseKeepOpen(
            val eventData: String,
            val holdMs: Long = 2_000L,
            val headers: Map<String, String> = emptyMap(),
        ) : Action

        data class DropAfterRequest(val delayMs: Long = 0L) : Action

        data class Oversized(val totalBytes: Long = 17L * 1024L * 1024L) : Action
    }

    val requests = CopyOnWriteArrayList<Req>()
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val closed = AtomicBoolean(false)
    val port: Int get() = server.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    init {
        thread(start = true, isDaemon = true, name = "fake-mcp-accept") {
            var idx = 0
            while (!closed.get()) {
                val client = try {
                    server.accept()
                } catch (_: SocketException) {
                    break
                }
                val connIdx = idx++
                thread(start = true, isDaemon = true, name = "fake-mcp-conn-$connIdx") {
                    handleConnection(client, connIdx)
                }
            }
        }
    }

    private fun handleConnection(client: Socket, connIdx: Int) {
        client.use { s ->
            s.soTimeout = 10_000
            val inp = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            while (!closed.get() && !s.isClosed) {
                val req = try {
                    readRequest(inp) ?: break
                } catch (_: Exception) {
                    break
                }
                requests += req
                when (val a = handler(req, out, connIdx)) {
                    is Action.DropAfterRequest -> {
                        if (a.delayMs > 0) Thread.sleep(a.delayMs)
                        s.close()
                        break
                    }
                    is Action.SseKeepOpen -> {
                        val head = buildString {
                            append("HTTP/1.1 200 OK\r\n")
                            append("Content-Type: text/event-stream\r\n")
                            append("Connection: close\r\n")
                            for ((k, v) in a.headers) append("$k: $v\r\n")
                            append("\r\n")
                            append("data: ${a.eventData}\n\n")
                        }
                        out.write(head.toByteArray(Charsets.UTF_8))
                        out.flush()
                        try { Thread.sleep(a.holdMs) } catch (_: Exception) {}
                        break
                    }
                    is Action.Oversized -> {
                        val head = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${a.totalBytes}\r\nConnection: close\r\n\r\n"
                        out.write(head.toByteArray(Charsets.UTF_8))
                        out.flush()
                        val chunk = ByteArray(64 * 1024) { 'a'.code.toByte() }
                        var sent = 0L
                        while (sent < a.totalBytes && !closed.get()) {
                            val n = minOf(chunk.size.toLong(), a.totalBytes - sent).toInt()
                            try {
                                out.write(chunk, 0, n)
                                out.flush()
                            } catch (_: Exception) {
                                break
                            }
                            sent += n
                        }
                        break
                    }
                    is Action.Respond -> {
                        if (a.delayMs > 0) Thread.sleep(a.delayMs)
                        val bodyBytes = a.body.toByteArray(Charsets.UTF_8)
                        val conn = if (a.keepAlive) "keep-alive" else "close"
                        val head = buildString {
                            append("HTTP/1.1 ${a.code} Status\r\n")
                            append("Content-Type: ${a.contentType}\r\n")
                            append("Content-Length: ${bodyBytes.size}\r\n")
                            append("Connection: $conn\r\n")
                            for ((k, v) in a.headers) append("$k: $v\r\n")
                            append("\r\n")
                        }
                        out.write(head.toByteArray(Charsets.UTF_8))
                        out.write(bodyBytes)
                        out.flush()
                        if (!a.keepAlive) break
                    }
                }
            }
        }
    }

    private fun readRequest(input: BufferedInputStream): Req? {
        val line = readLine(input) ?: return null
        if (line.isEmpty()) return null
        val parts = line.split(' ')
        if (parts.size < 2) return null
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val h = readLine(input) ?: break
            if (h.isEmpty()) break
            val idx = h.indexOf(':')
            if (idx > 0) headers[h.substring(0, idx).trim().lowercase()] = h.substring(idx + 1).trim()
        }
        val body = when {
            headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true -> {
                val sb = StringBuilder()
                while (true) {
                    val szLine = readLine(input) ?: break
                    val sz = szLine.substringBefore(';').trim().toIntOrNull(16) ?: break
                    if (sz == 0) { readLine(input); break }
                    val buf = ByteArray(sz)
                    var r = 0
                    while (r < sz) {
                        val n = input.read(buf, r, sz - r)
                        if (n < 0) break
                        r += n
                    }
                    sb.append(String(buf, 0, r, Charsets.UTF_8))
                    readLine(input)
                }
                sb.toString()
            }
            else -> {
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len <= 0) "" else {
                    val buf = ByteArray(len)
                    var r = 0
                    while (r < len) {
                        val n = input.read(buf, r, len - r)
                        if (n < 0) break
                        r += n
                    }
                    String(buf, 0, r, Charsets.UTF_8)
                }
            }
        }
        return Req(parts[0], parts[1], headers, body)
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
