package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.mcpclient.HeaderBook.Companion.callerHeaders
import com.shlok.ezer.core.engine.net.awaitBody
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.InputStream

/** One POST for each request. The answer is a JSON message, or a stream of events that is read only up to the answer. */
class HttpMcpEndpoint private constructor(
    serverId: String,
    private val address: HttpUrl,
    http: OkHttpClient,
    timeoutSec: Int,
    override val headers: HeaderBook,
) : McpLink(serverId, timeoutSec) {
    private val posts = WebPosts(http, timeoutSec)
    @Volatile private var session: String? = null
    @Volatile private var version: String? = null

    override fun agreed(version: String) { this.version = version }

    override suspend fun exchange(id: Long, method: String, text: String, headers: Map<String, String>, trip: Trip): JsonObject {
        val known = session
        return posts.post(request(headers, known), text, trip) { call ->
            call.awaitBody { response ->
                if (response.code == 404 && known != null) {
                    throw McpSessionLostException("MCP server request failed: MCP session expired (HTTP 404) for $method")
                }
                WebPosts.refusal(response.code, method)?.let { throw it }
                if (method == "initialize") session = response.header(SESSION)?.takeIf { it.isNotBlank() }
                answer(response, id) ?: throw McpAnswerLostException("MCP server returned no response for $method")
            }
        }
    }

    private fun answer(response: Response, id: Long): JsonObject? {
        val body = response.body?.byteStream() ?: return null
        if (response.header("Content-Type").orEmpty().trim().startsWith("text/event-stream", ignoreCase = true)) return fromEvents(body, id)
        val messages = received(body.readAtMost(MAX_ANSWER_BYTES))
        return messages.firstOrNull { RpcMessages.answers(it, id) }
            // Without an id when the server could not read the request. Here it can only mean this one.
            ?: messages.singleOrNull()?.takeIf { (it["id"] ?: JsonNull) is JsonNull && it["error"] is JsonObject }
    }

    private fun fromEvents(body: InputStream, id: Long): JsonObject? {
        val events = EventReader(body)
        while (true) {
            val event = events.next() ?: return null
            for (message in received(event.data)) {
                if (RpcMessages.answers(message, id)) return message
                if (RpcMessages.isQuestion(message)) question(message)
            }
        }
    }

    override suspend fun send(text: String, headers: Map<String, String>) =
        posts.post(request(headers, session), text, Trip()) { it.awaitBody { } }

    private fun request(headers: Map<String, String>, session: String?): Request.Builder =
        Request.Builder().url(address).header("Accept", "application/json, text/event-stream").callerHeaders(headers).apply {
            version?.let { own("MCP-Protocol-Version", it) }
            session?.let { own("MCP-Session-Id", it) }
        }

    private fun Request.Builder.own(name: String, value: String) = try {
        header(name, value)
    } catch (e: IllegalArgumentException) {
        throw McpClientException("MCP server sent an unusable $name")
    }

    /** A broken link leaves the other calls alone, they may still get their answers. The goodbye needs the login too. */
    override fun release(broken: Boolean) {
        if (broken) return
        posts.stop()
        val known = session ?: return
        try {
            posts.inBackground(request(headers.last, known).delete().build())
        } catch (e: McpClientException) {
            // Without usable headers there is no goodbye. The server ends the session by itself.
        }
    }

    companion object {
        private const val SESSION = "Mcp-Session-Id"

        /** [renewHeaders] is asked once after a 401 when [headerSource] still gives the refused login. */
        suspend fun connect(
            serverId: String,
            url: String,
            http: OkHttpClient = OkHttpClient(),
            headers: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Ezer",
            clientVersion: String = "1",
            protocolVersion: String = "2025-03-26",
            headerSource: (suspend () -> Map<String, String>)? = null,
            renewHeaders: (suspend () -> Map<String, String>)? = null,
        ): Result<HttpMcpEndpoint> = try {
            WebPosts.checkedTimeout(timeoutSec)
            Result.success(HttpMcpEndpoint(serverId, WebPosts.address(url), http, timeoutSec, HeaderBook(headers, headerSource, renewHeaders)))
        } catch (e: Exception) {
            Result.failure(e)
        }.fold({ it.opened(clientName, clientVersion, protocolVersion) }, { Result.failure(it) })
    }
}
