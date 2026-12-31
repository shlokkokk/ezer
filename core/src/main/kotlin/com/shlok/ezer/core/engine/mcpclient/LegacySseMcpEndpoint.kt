package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.mcpclient.HeaderBook.Companion.callerHeaders
import com.shlok.ezer.core.engine.net.awaitBody
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The older way: one long GET brings all answers, requests are posted to an address that the server names on it first. */
class LegacySseMcpEndpoint private constructor(
    serverId: String,
    private val address: HttpUrl,
    http: OkHttpClient,
    private val timeoutSec: Int,
    override val headers: HeaderBook,
) : McpLink(serverId, timeoutSec) {
    private val posts = WebPosts(http, timeoutSec)
    // A dispatcher of its own: a stream that never ends would take one of the few places for requests to the same host.
    private val streams = http.newBuilder().followRedirects(false).followSslRedirects(false).dispatcher(Dispatcher())
        .connectTimeout(timeoutSec.toLong(), TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()
    private val waiters = Waiters()
    @Volatile private var stream: Call? = null
    @Volatile private var mailbox: HttpUrl? = null
    @Volatile private var heardAtNanos = System.nanoTime()

    private suspend fun listen() {
        val first = ownFault { headers.current() }
        try {
            open(first)
        } catch (e: McpLoginRefusedException) {
            open(ownFault { headers.after(first) } ?: throw e)
        }
    }

    private suspend fun open(headers: Map<String, String>) {
        val named = CompletableDeferred<HttpUrl>()
        val call = streams.newCall(Request.Builder().url(address).callerHeaders(headers).header("Accept", "text/event-stream").build())
        stream = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = over(e)

            override fun onResponse(call: Call, response: Response) {
                val fault = try {
                    response.use { read(it, named) }
                    null
                } catch (e: Throwable) {
                    e
                }
                over(fault ?: McpClientException("MCP server request failed: the event stream ended"))
            }

            /** Before the address is known only [open] has to hear of it. */
            private fun over(e: Throwable) {
                if (!named.completeExceptionally(e)) end(broken = true)
            }
        })
        mailbox = withTimeoutOrNull(minOf(timeoutSec, MAX_WAIT_SEC) * 1_000L) { named.await() }
            ?: throw McpClientException("MCP server request failed: no endpoint event on the event stream")
    }

    private fun read(response: Response, named: CompletableDeferred<HttpUrl>) {
        WebPosts.refusal(response.code, "the event stream")?.let { throw it }
        val events = EventReader(response.body?.byteStream() ?: return) { heardAtNanos = System.nanoTime() }
        while (alive) {
            val event = events.next() ?: return
            if (event.name == "endpoint") {
                mailboxOf(address, event.data)?.let(named::complete)
                continue
            }
            if (!named.isCompleted || event.name !in ANSWERS) continue
            received(event.data).forEach { if (RpcMessages.isQuestion(it)) question(it) else waiters.answered(it) }
        }
    }

    override suspend fun exchange(id: Long, method: String, text: String, headers: Map<String, String>, trip: Trip): JsonObject =
        waiters.exchange(id) { post(text, headers, trip, method) }

    override suspend fun send(text: String, headers: Map<String, String>) = post(text, headers, Trip(), "a notification")

    private suspend fun post(text: String, headers: Map<String, String>, trip: Trip, what: String) {
        val to = mailbox ?: throw McpSessionLostException("MCP server request failed: there is no connection")
        posts.post(Request.Builder().url(to).callerHeaders(headers), text, trip) { call ->
            call.awaitBody { response ->
                if (response.code == 404) throw McpSessionLostException("MCP server request failed: MCP session expired (HTTP 404) for $what")
                WebPosts.refusal(response.code, what)?.let { throw it }
            }
        }
    }

    /** A stream that stayed silent the whole time is dead, for example after a change of the network. The next call opens a new one. */
    override fun unanswered(trip: Trip) {
        if (!trip.left || heardAtNanos - trip.leftAtNanos < 0) end(broken = true)
    }

    override fun release(broken: Boolean) {
        waiters.endAll()
        stream?.cancel()
        posts.stop()
    }

    companion object {
        private const val MAX_WAIT_SEC = 15
        /** An event without a name is a `message`. */
        private val ANSWERS = setOf("", "message")

        /** Null for an address that would carry the login to somebody else. */
        internal fun mailboxOf(base: HttpUrl, named: String): HttpUrl? = base.resolve(named.trim())?.takeIf {
            it.host == base.host && (it.isHttps || !base.isHttps) && it.username.isEmpty() && it.password.isEmpty()
        }

        /** [renewHeaders] is asked once after a 401 when [headerSource] still gives the refused login. */
        suspend fun connect(
            serverId: String,
            url: String,
            http: OkHttpClient = OkHttpClient(),
            headers: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Ezer",
            clientVersion: String = "1",
            protocolVersion: String = "2024-11-05",
            headerSource: (suspend () -> Map<String, String>)? = null,
            renewHeaders: (suspend () -> Map<String, String>)? = null,
        ): Result<LegacySseMcpEndpoint> = try {
            WebPosts.checkedTimeout(timeoutSec)
            Result.success(LegacySseMcpEndpoint(serverId, WebPosts.address(url), http, timeoutSec, HeaderBook(headers, headerSource, renewHeaders)))
        } catch (e: Exception) {
            Result.failure(e)
        }.fold({ it.opened(clientName, clientVersion, protocolVersion) { listen() } }, { Result.failure(it) })
    }
}
