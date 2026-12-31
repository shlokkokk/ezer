package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.device.OwnListeningPortsRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Where a browser on this phone comes back to after a sign-in. Other programs on the phone can reach it too, so none of them may block it
 * by saying nothing or by never ending.
 */
class LoopbackCallback private constructor(private val server: ServerSocket) : Closeable {
    val port: Int = server.localPort
    val redirectUri: String = redirectUri(HOST)
    private val open = ConcurrentHashMap.newKeySet<Socket>()

    /** A search for the adb port must not knock here and use up the sign-in. */
    init { OwnListeningPortsRegistry.add(port) }

    fun redirectUri(host: String): String = "http://$host:$port$PATH"

    /**
     * Waits for the first request that [accept] agrees to and answers it with [page], which may take its time. Everything else is turned away
     * and the waiting goes on. Null when nobody came within [timeoutMs].
     */
    suspend fun await(timeoutMs: Long, accept: (Map<String, String>) -> Boolean = { true }, page: suspend (Map<String, String>) -> String): Map<String, String>? =
        withContext(Dispatchers.IO) {
            val came = CompletableDeferred<Map<String, String>>()
            val answered = CompletableDeferred<Unit>()
            coroutineScope {
                val taken = AtomicBoolean()
                val listener = launch {
                    while (true) {
                        val socket = try { server.accept() } catch (e: IOException) { break }
                        if (open.size >= MAX_OPEN) { socket.close(); continue }
                        open += socket
                        launch {
                            socket.use {
                                val query = readQuery(socket)
                                val params = query.params
                                if (params == null || !accept(params) || !taken.compareAndSet(false, true)) return@use socket.answer(if (query.found) BAD_REQUEST else NOT_FOUND)
                                came.complete(params)
                                try {
                                    socket.answer("200 OK", "text/html; charset=utf-8", page(params))
                                    answered.complete(Unit)
                                } catch (e: Throwable) {
                                    answered.completeExceptionally(e)
                                }
                            }
                        }.invokeOnCompletion { open -= socket }
                    }
                }
                try {
                    withTimeoutOrNull(timeoutMs) { came.await() }?.also { answered.await() }
                } finally {
                    // Threads that wait on a socket only wake up when it is closed.
                    close()
                    listener.cancel()
                }
            }
        }

    override fun close() {
        OwnListeningPortsRegistry.remove(port)
        server.close()
        for (socket in open) try { socket.close() } catch (e: IOException) { }
    }

    /** [found] says whether the address was right. */
    private class Query(val found: Boolean, val params: Map<String, String>?)

    private fun readQuery(socket: Socket): Query {
        val first = try { readHead(socket) } catch (e: IOException) { null } ?: return Query(false, null)
        val words = first.split(' ')
        val target = words.getOrNull(1).orEmpty()
        if (words.size != 3 || words[0] != "GET" || target.substringBefore('?') != PATH) return Query(false, null)
        return Query(true, parseQuery(target.substringAfter('?', "")))
    }

    /** The first line of the request. Everything before the empty line has to come soon and must not be too long. */
    private fun readHead(socket: Socket): String? {
        val end = System.nanoTime() + READ_MS * 1_000_000
        val head = ByteArrayOutputStream()
        val part = ByteArray(2_048)
        while (true) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) throw SocketTimeoutException()
            socket.soTimeout = left.toInt() + 1
            val count = socket.getInputStream().read(part)
            if (count < 0) return null
            head.write(part, 0, count)
            val text = head.toString(Charsets.ISO_8859_1.name())
            if ("\r\n\r\n" in text || "\n\n" in text) return text.substringBefore('\n').trimEnd('\r')
            if (head.size() > MAX_HEAD) return null
        }
    }

    private fun Socket.answer(status: String, type: String = "text/plain", body: String = status.substringAfter(' ')) {
        val bytes = body.toByteArray()
        val head = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        // The browser may be gone. What it brought counts all the same.
        try { getOutputStream().run { write(head.toByteArray() + bytes); flush() } } catch (e: IOException) { }
    }

    companion object {
        const val HOST = "127.0.0.1"
        const val PATH = "/auth/callback"
        private const val NOT_FOUND = "404 Not Found"
        private const val BAD_REQUEST = "400 Bad Request"
        private const val READ_MS = 5_000L
        private const val MAX_HEAD = 32 * 1024
        private const val MAX_OPEN = 16

        /** Reachable from this phone only. Port 0 takes any free one. */
        fun open(port: Int = 0): LoopbackCallback = LoopbackCallback(ServerSocket(port, MAX_OPEN, InetAddress.getByName(HOST)))

        /** Never fails: what is not written correctly stays as it is. The last of several with one name counts. */
        fun parseQuery(query: String): Map<String, String> = query.split('&').filter { it.isNotEmpty() }.associate { decoded(it.substringBefore('=')) to decoded(it.substringAfter('=', "")) }

        private fun decoded(text: String): String = try { URLDecoder.decode(text, "UTF-8") } catch (e: IllegalArgumentException) { text }
    }
}
