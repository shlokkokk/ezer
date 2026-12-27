package com.shlok.ezer.core.engine.remote

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class HttpProtocolException(val status: Int, message: String) : IOException(message)

class HttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: ByteArray,
    val remote: InetAddress,
    val query: String = "",
    val source: String = remote.hostAddress ?: "?",
    val accessOwner: String? = null,
    val accessClient: RemoteOAuth.ClientRef? = null,
    val watch: ConnectionWatch? = null,
    val accessGrant: String? = null,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    val connection: String get() = header("user-agent")?.take(80)?.let { "$source|$it" } ?: source

    fun ownedBy(owner: String, client: RemoteOAuth.ClientRef? = null, grant: String? = null): HttpRequest =
        HttpRequest(method, path, headers, body, remote, query, source, owner, client, watch, grant)

    fun watched(watch: ConnectionWatch): HttpRequest =
        HttpRequest(method, path, headers, body, remote, query, source, accessOwner, accessClient, watch, accessGrant)
}

class HttpResponse(
    val status: Int,
    val body: ByteArray = ByteArray(0),
    val headers: Map<String, String> = emptyMap(),
) {
    companion object {
        fun json(status: Int, text: String, extra: Map<String, String> = emptyMap()): HttpResponse =
            HttpResponse(
                status,
                text.toByteArray(StandardCharsets.UTF_8),
                mapOf("Content-Type" to "application/json; charset=utf-8") + extra,
            )

        fun empty(status: Int, extra: Map<String, String> = emptyMap()): HttpResponse =
            HttpResponse(status, ByteArray(0), extra)
    }
}

class MiniHttpServer(
    private val bind: InetSocketAddress,
    private val handler: (HttpRequest) -> HttpResponse,
    private val accept: (InetAddress, InetAddress) -> Boolean = { _, _ -> true },
    private val maxConnections: Int = 16,
    private val readTimeoutMs: Int = 30_000,
    private val onError: (Throwable) -> Unit = {},
    private val newSocket: () -> ServerSocket = ::ServerSocket,
    private val idleTimeoutMs: Int = minOf(readTimeoutMs, IDLE_KEEPALIVE_MS),
    private val maxPerAddress: Int = if (maxConnections >= 8) 4 else maxConnections,
) {
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val running = AtomicBoolean(false)
    private val active = AtomicInteger(0)
    private val perAddress = ConcurrentHashMap<String, AtomicInteger>()

    val port: Int get() = serverSocket?.localPort ?: bind.port

    @Synchronized
    fun start() {
        if (running.get()) return
        val ss = newSocket()
        ss.reuseAddress = true
        ss.bind(bind, BACKLOG)
        serverSocket = ss
        running.set(true)
        acceptThread = Thread({ acceptLoop(ss) }, "remote-accept").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get()) {
            val socket = try {
                ss.accept()
            } catch (e: IOException) {
                if (!running.get()) return
                onError(e)
                try {
                    Thread.sleep(ACCEPT_RETRY_MS)
                } catch (_: InterruptedException) {
                    return
                }
                continue
            }
            val remote = socket.inetAddress
            val local = socket.localAddress
            if (remote == null || local == null || !safeAccept(local, remote)) {
                closeQuietly(socket)
                continue
            }
            val addrKey = remote.hostAddress ?: "?"
            val total = active.incrementAndGet()
            val addrCount = perAddress.computeIfAbsent(addrKey) { AtomicInteger(0) }.incrementAndGet()
            if (total > maxConnections || addrCount > maxPerAddress) {
                active.decrementAndGet()
                decrementAddress(addrKey)
                sendBusy(socket)
                continue
            }
            val t = Thread({
                try {
                    serve(socket, remote)
                } catch (e: Throwable) {
                    onError(e)
                } finally {
                    closeQuietly(socket)
                    active.decrementAndGet()
                    decrementAddress(addrKey)
                }
            }, "remote-conn")
            t.isDaemon = true
            t.start()
        }
    }

    private fun safeAccept(local: InetAddress, remote: InetAddress): Boolean = try {
        accept(local, remote)
    } catch (e: Throwable) {
        onError(e)
        false
    }

    private fun decrementAddress(key: String) {
        perAddress.computeIfPresent(key) { _, c ->
            if (c.decrementAndGet() <= 0) null else c
        }
    }

    private fun sendBusy(socket: Socket) {
        try {
            socket.soTimeout = BUSY_TIMEOUT_MS
            write(socket.getOutputStream(), HttpResponse.json(503, """{"error":"busy"}"""), close = true)
        } catch (_: IOException) {
        } finally {
            closeQuietly(socket)
        }
    }

    private fun serve(socket: Socket, remote: InetAddress) {
        val input = BufferedInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        var first = true
        while (running.get()) {
            socket.soTimeout = if (first) readTimeoutMs else idleTimeoutMs
            first = false
            val req = try {
                readRequest(input, remote, output) ?: return
            } catch (e: HttpProtocolException) {
                val resp = HttpResponse(e.status, (e.message ?: "error").toByteArray(StandardCharsets.UTF_8))
                try {
                    write(output, resp, close = true)
                } catch (_: IOException) {
                }
                return
            } catch (_: SocketTimeoutException) {
                return
            } catch (_: IOException) {
                return
            }
            socket.soTimeout = readTimeoutMs
            val closeAfter = wantsClose(req)
            val headOnly = req.method.equals("HEAD", ignoreCase = true)
            var watcher: Watcher? = null
            val resp = try {
                val watch = ConnectionWatch { w ->
                    watcher = Watcher(socket, input, w, Watcher.TICK_MS)
                }
                try {
                    handler(req.watched(watch))
                } finally {
                    watcher?.stop()
                }
            } catch (e: Throwable) {
                onError(e)
                HttpResponse.empty(500)
            }
            try {
                write(output, resp, close = closeAfter, headOnly = headOnly)
            } catch (e: IllegalArgumentException) {
                onError(e)
                return
            } catch (_: IOException) {
                return
            }
            if (closeAfter) return
        }
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    internal class Watcher(
        private val socket: Socket,
        private val input: BufferedInputStream,
        val watch: ConnectionWatch,
        private val tickMs: Int = TICK_MS,
    ) {
        private val stopped = AtomicBoolean(false)
        private val soTimeoutLock = Any()
        private val savedTimeout: Int = try {
            synchronized(soTimeoutLock) { socket.soTimeout }
        } catch (_: IOException) {
            -1
        }
        private val thread = Thread({ loop() }, "remote-watch").apply {
            isDaemon = true
            start()
        }

        private fun loop() {
            if (savedTimeout < 0) {
                watch.markGone()
                return
            }
            try {
                while (!stopped.get() && !watch.isGone) {
                    synchronized(soTimeoutLock) {
                        if (stopped.get()) return
                        try {
                            socket.soTimeout = tickMs
                        } catch (_: IOException) {
                            watch.markGone()
                            return
                        }
                    }
                    try {
                        input.mark(1)
                        val b = input.read()
                        if (b == -1) {
                            if (!stopped.get()) watch.markGone()
                            return
                        }
                        input.reset()
                        return
                    } catch (_: SocketTimeoutException) {
                        if (stopped.get()) return
                    } catch (_: IOException) {
                        if (!stopped.get()) watch.markGone()
                        return
                    }
                }
            } finally {
                synchronized(soTimeoutLock) {
                    if (!stopped.get()) {
                        try {
                            socket.soTimeout = savedTimeout
                        } catch (_: IOException) {
                        }
                    }
                }
            }
        }

        fun stop() {
            val shouldRestore = synchronized(soTimeoutLock) {
                val first = stopped.compareAndSet(false, true)
                if (first && savedTimeout >= 0) {
                    try {
                        socket.soTimeout = savedTimeout
                    } catch (_: IOException) {
                    }
                }
                first
            }
            if (!shouldRestore) return
            thread.interrupt()
            try {
                thread.join(STOP_JOIN_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        companion object {
            const val TICK_MS = 100
            private const val STOP_JOIN_MS = 250L
        }
    }

    companion object {
        const val MAX_HEAD = 16 * 1024
        const val MAX_BODY = 256 * 1024
        private const val BACKLOG = 32
        private const val ACCEPT_RETRY_MS = 500L
        private const val BUSY_TIMEOUT_MS = 2_000
        private const val IDLE_KEEPALIVE_MS = 5_000
        private const val MAX_HEADER_COUNT = 100

        private val REASONS = mapOf(
            200 to "OK",
            201 to "Created",
            202 to "Accepted",
            204 to "No Content",
            302 to "Found",
            400 to "Bad Request",
            401 to "Unauthorized",
            403 to "Forbidden",
            404 to "Not Found",
            405 to "Method Not Allowed",
            406 to "Not Acceptable",
            409 to "Conflict",
            410 to "Gone",
            413 to "Payload Too Large",
            415 to "Unsupported Media Type",
            429 to "Too Many Requests",
            431 to "Request Header Fields Too Large",
            500 to "Internal Server Error",
            502 to "Bad Gateway",
            503 to "Service Unavailable",
        )

        fun readRequest(input: InputStream, remote: InetAddress, output: OutputStream? = null): HttpRequest? {
            val headBytes = readHead(input) ?: return null
            val text = headBytes.toString(StandardCharsets.ISO_8859_1)
            val lines = text.split("\r\n")
            if (lines.isEmpty()) throw HttpProtocolException(400, "bad request line")
            val reqParts = lines[0].split(' ')
            if (reqParts.size != 3) throw HttpProtocolException(400, "bad request line")
            val method = reqParts[0]
            val target = reqParts[1]
            val version = reqParts[2]
            if (method.isEmpty() || !version.startsWith("HTTP/1.")) {
                throw HttpProtocolException(400, "bad request line")
            }
            val headers = linkedMapOf<String, String>()
            var count = 0
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isEmpty()) throw HttpProtocolException(400, "bad header")
                count++
                if (count > MAX_HEADER_COUNT) throw HttpProtocolException(431, "head too large")
                val colon = line.indexOf(':')
                if (colon <= 0) throw HttpProtocolException(400, "bad header")
                val name = line.substring(0, colon)
                if (name.any { it == ' ' || it.code < 0x20 || it.code == 0x7f }) {
                    throw HttpProtocolException(400, "bad header")
                }
                val value = line.substring(colon + 1).trim()
                if (value.any { it.code < 0x20 || it.code == 0x7f }) {
                    throw HttpProtocolException(400, "bad header")
                }
                val key = name.lowercase()
                val existing = headers[key]
                if (existing != null) {
                    if (key == "content-length" && existing != value) {
                        throw HttpProtocolException(400, "conflicting length")
                    }
                    if (key != "content-length") {
                        headers[key] = "$existing, $value"
                    }
                } else {
                    headers[key] = value
                }
            }
            val te = headers["transfer-encoding"]
            val cl = headers["content-length"]
            if (te != null && cl != null) {
                throw HttpProtocolException(400, "conflicting length")
            }
            val expect = headers["expect"]
            if (expect != null && expect.equals("100-continue", ignoreCase = true) && output != null) {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                output.flush()
            }
            val body = when {
                te != null -> {
                    if (!te.equals("chunked", ignoreCase = true)) {
                        throw HttpProtocolException(400, "bad header")
                    }
                    readChunked(input)
                }
                cl != null -> {
                    val len = cl.toLongOrNull() ?: throw HttpProtocolException(400, "bad length")
                    if (len < 0) throw HttpProtocolException(400, "bad length")
                    if (len > MAX_BODY) throw HttpProtocolException(413, "body too large")
                    readExact(input, len.toInt())
                }
                else -> ByteArray(0)
            }
            val qIdx = target.indexOf('?')
            val path = if (qIdx >= 0) target.substring(0, qIdx) else target
            val query = if (qIdx >= 0) target.substring(qIdx + 1) else ""
            if (!path.startsWith("/")) throw HttpProtocolException(400, "bad request line")
            return HttpRequest(method, path, headers, body, remote, query)
        }

        fun write(output: OutputStream, r: HttpResponse, close: Boolean, headOnly: Boolean = false) {
            val reason = REASONS[r.status] ?: "Status"
            val sb = StringBuilder()
            sb.append("HTTP/1.1 ").append(r.status).append(' ').append(reason).append("\r\n")
            var hasCache = false
            for ((k, v) in r.headers) {
                if (k.any { it.code < 0x20 || it.code == 0x7f } || v.any { it.code < 0x20 || it.code == 0x7f }) {
                    throw IllegalArgumentException("Control characters not allowed in response header")
                }
                if (k.equals("content-length", ignoreCase = true) || k.equals("connection", ignoreCase = true)) continue
                if (k.equals("cache-control", ignoreCase = true)) hasCache = true
                sb.append(k).append(": ").append(v).append("\r\n")
            }
            sb.append("Content-Length: ").append(r.body.size).append("\r\n")
            if (!hasCache) sb.append("Cache-Control: no-store\r\n")
            if (close) sb.append("Connection: close\r\n")
            sb.append("\r\n")
            output.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
            if (!headOnly && r.body.isNotEmpty()) {
                output.write(r.body)
            }
            output.flush()
        }

        private fun wantsClose(req: HttpRequest): Boolean {
            val conn = req.header("connection") ?: return false
            return conn.split(',').any { it.trim().equals("close", ignoreCase = true) }
        }

        private fun readHead(input: InputStream): ByteArray? {
            val buf = ByteArrayOutputStream()
            var skippedLead = false
            var b0 = -1
            var b1 = -1
            var b2 = -1
            while (true) {
                val b = input.read()
                if (b == -1) {
                    if (buf.size() == 0) return null
                    throw HttpProtocolException(400, "truncated head")
                }
                if (!skippedLead && (b == '\r'.code || b == '\n'.code)) continue
                skippedLead = true
                if (buf.size() >= MAX_HEAD) throw HttpProtocolException(431, "head too large")
                buf.write(b)
                if (b0 == '\r'.code && b1 == '\n'.code && b2 == '\r'.code && b == '\n'.code) {
                    val arr = buf.toByteArray()
                    return arr.copyOfRange(0, arr.size - 4)
                }
                b0 = b1
                b1 = b2
                b2 = b
            }
        }

        private fun readExact(input: InputStream, len: Int): ByteArray {
            val out = ByteArray(len)
            var pos = 0
            while (pos < len) {
                val r = input.read(out, pos, len - pos)
                if (r == -1) throw HttpProtocolException(400, "truncated body")
                pos += r
            }
            return out
        }

        private fun readChunked(input: InputStream): ByteArray {
            val out = ByteArrayOutputStream()
            while (true) {
                val line = readLine(input, 1024) ?: throw HttpProtocolException(400, "truncated chunk")
                val sizeStr = line.substringBefore(';').trim()
                if (sizeStr.isEmpty() || !sizeStr.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                    throw HttpProtocolException(400, "bad chunk")
                }
                val size = sizeStr.toLongOrNull(16) ?: throw HttpProtocolException(400, "bad chunk")
                if (size < 0) throw HttpProtocolException(400, "bad chunk")
                if (size > MAX_BODY || out.size().toLong() + size > MAX_BODY) {
                    throw HttpProtocolException(413, "body too large")
                }
                if (size == 0L) {
                    var trailerLines = 0
                    var trailerBytes = 0
                    while (true) {
                        val trailer = readLine(input, 1024) ?: throw HttpProtocolException(400, "truncated chunk")
                        if (trailer.isEmpty()) break
                        trailerLines++
                        trailerBytes += trailer.length + 2
                        if (trailerLines > MAX_HEADER_COUNT || trailerBytes > MAX_HEAD) {
                            throw HttpProtocolException(431, "head too large")
                        }
                    }
                    return out.toByteArray()
                }
                val chunk = try {
                    readExact(input, size.toInt())
                } catch (_: EOFException) {
                    throw HttpProtocolException(400, "truncated chunk")
                }
                out.write(chunk)
                val after = readLine(input, 64) ?: throw HttpProtocolException(400, "truncated chunk")
                if (after.isNotEmpty()) throw HttpProtocolException(400, "bad chunk")
            }
        }

        private fun readLine(input: InputStream, maxLen: Int): String? {
            val buf = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) {
                    if (buf.size() == 0) return null
                    throw HttpProtocolException(400, "truncated chunk")
                }
                if (b == '\n'.code) {
                    val arr = buf.toByteArray()
                    val end = if (arr.isNotEmpty() && arr[arr.size - 1] == '\r'.code.toByte()) arr.size - 1 else arr.size
                    return String(arr, 0, end, StandardCharsets.ISO_8859_1)
                }
                if (buf.size() >= maxLen) throw HttpProtocolException(400, "chunk line too long")
                buf.write(b)
            }
        }
    }
}
