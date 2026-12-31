package com.shlok.ezer.core.engine.web.cdp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

interface CdpStream : Closeable {
    val input: InputStream
    val output: OutputStream
}

/** Opens a connection to the DevTools of a WebView. The app does it with a local socket. */
fun interface CdpTransport { fun open(endpoint: String): CdpStream }

class CdpTimeoutException(val method: String, val timeoutMs: Long) : IOException("$method got no answer within $timeoutMs ms")

@Serializable
data class CdpTargetInfo(val id: String, val type: String = "", val url: String = "", val title: String = "", val webSocketDebuggerUrl: String? = null)

@Serializable
data class CdpBrowserVersion(
    @SerialName("Browser") val browser: String = "", @SerialName("Protocol-Version") val protocolVersion: String = "", @SerialName("User-Agent") val userAgent: String = "",
    val webSocketDebuggerUrl: String? = null,
)

/** Which pages the DevTools offer. */
object CdpDiscovery {
    const val DEFAULT_HOST: String = "localhost"
    const val DEFAULT_TIMEOUT_MS: Long = 5_000
    private const val MAX_BODY = 8 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    suspend fun version(transport: CdpTransport, endpoint: String, host: String = DEFAULT_HOST, timeoutMs: Long = DEFAULT_TIMEOUT_MS): CdpBrowserVersion =
        parseVersion(get(transport, endpoint, "/json/version", host, timeoutMs))

    suspend fun list(transport: CdpTransport, endpoint: String, host: String = DEFAULT_HOST, timeoutMs: Long = DEFAULT_TIMEOUT_MS): List<CdpTargetInfo> =
        parseList(get(transport, endpoint, "/json/list", host, timeoutMs))

    fun parseVersion(body: String): CdpBrowserVersion = json.decodeFromString(body)
    fun parseList(body: String): List<CdpTargetInfo> = json.decodeFromString(body)

    fun webSocketPath(webSocketUrl: String): String = "/" + webSocketUrl.substringAfter("://").substringAfter('/', "")

    suspend fun get(transport: CdpTransport, endpoint: String, path: String, host: String = DEFAULT_HOST, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String =
        withStreamDeadline(timeoutMs, "GET $path", { transport.open(endpoint) }, keepOpen = false) { s ->
            s.output.write("GET $path HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray())
            s.output.flush()
            val input = s.input.buffered()
            val status = Http.readLine(input) ?: throw EOFException("no HTTP answer to $path")
            val headers = Http.readHeaders(input)
            if (status.split(' ').getOrNull(1) != "200") throw IOException("GET $path: $status")
            val length = headers["content-length"]?.toIntOrNull()
            val body = when {
                headers["transfer-encoding"].equals("chunked", true) -> Http.readChunked(input)
                else -> Http.readUpTo(input, minOf(length ?: MAX_BODY, MAX_BODY)).also { if (length != null && it.size < length) throw EOFException("HTTP body truncated") }
            }
            String(body)
        }
}

/** Blocking reads cannot be cancelled, only their stream can be closed. This is where they run, so that nobody has to wait for them. */
private val blocking = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Runs [block] on a stream and closes that when it takes too long, fails or is no longer wanted. With [keepOpen] a good result keeps it. */
suspend fun <S : Closeable, T> withStreamDeadline(timeoutMs: Long, what: String, open: () -> S, keepOpen: Boolean, block: (S) -> T): T {
    val stream = AtomicReference<S?>()
    val given = AtomicBoolean()
    fun close() { given.set(true); stream.getAndSet(null)?.let { runCatching { it.close() } } }
    val work = blocking.async {
        val s = open()
        stream.set(s)
        // Too late already: whoever waited has gone while the stream was being opened.
        if (given.get()) { close(); throw CancellationException("$what is no longer wanted") }
        block(s)
    }
    var good = false
    try {
        val result = withTimeoutOrNull(timeoutMs) { Result.success(work.await()) } ?: throw CdpTimeoutException(what, timeoutMs)
        good = true
        return result.getOrThrow()
    } finally {
        if (!good || !keepOpen) { close(); work.cancel() }
    }
}
