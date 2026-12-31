package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ConnectionWatch
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.HttpRequest
import com.shlok.ezer.core.engine.remote.HttpResponse
import com.shlok.ezer.core.engine.remote.PhoneTools
import com.shlok.ezer.core.engine.remote.ProtocolEndpoint
import com.shlok.ezer.core.engine.remote.RemoteOAuth
import com.shlok.ezer.core.engine.remote.RemoteTaskService
import com.shlok.ezer.core.engine.remote.RemoteTasks
import com.shlok.ezer.core.engine.remote.RemoteUploads
import com.shlok.ezer.core.engine.remote.Upload
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.util.Collections

internal const val V = "2025-11-25"
internal const val MODERN = "2026-07-28"

/** Notes every call, so that a test sees what really reached the phone. */
internal open class NotingDesk(override val uploads: RemoteUploads? = NotingUploads()) : ExternalDesk {
    val calls: MutableList<String> = Collections.synchronizedList(ArrayList())
    val callers: MutableList<ExternalDesk.Caller> = Collections.synchronizedList(ArrayList())
    val gaveUp: MutableList<Pair<String, Long>> = Collections.synchronizedList(ArrayList())
    val waited: MutableList<Pair<String, Long>> = Collections.synchronizedList(ArrayList())
    var hold = 1_234L
    var lines: List<ExternalDesk.Line> = emptyList()
    var answer: suspend (String) -> ExternalDesk.Reply = { ExternalDesk.Reply("c1", "Ezer: hello", "cur1") }
    var chunk: (Long) -> ExternalDesk.FileChunk = { ExternalDesk.FileChunk("a.txt", "text/plain", 3, null, it, byteArrayOf(1, 2, 3), null) }

    private suspend fun note(caller: ExternalDesk.Caller, call: String): ExternalDesk.Reply {
        callers += caller
        calls += call
        return answer(call)
    }

    override suspend fun send(caller: ExternalDesk.Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long) =
        note(caller, "send|$text|$conversation|$new|$attachments|$waitMs")
    override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long) =
        note(caller, "read|$conversation|$cursor|$waitMs")
    override suspend fun takeOver(caller: ExternalDesk.Caller, conversation: String?, waitMs: Long) = note(caller, "take|$conversation|$waitMs")
    override suspend fun giveBack(caller: ExternalDesk.Caller, conversation: String, done: String, waitMs: Long) =
        note(caller, "back|$conversation|$done|$waitMs")
    override fun list(caller: ExternalDesk.Caller): List<ExternalDesk.Line> { callers += caller; calls += "list"; return lines }
    override fun file(conversation: String, id: String, offset: Long, maxPicture: Int): ExternalDesk.FileChunk {
        calls += "file|$conversation|$id|$offset|$maxPicture"
        return chunk(offset)
    }
    override fun holdMs(caller: ExternalDesk.Caller) = hold
    override fun gaveUp(caller: ExternalDesk.Caller, afterMs: Long) { gaveUp += caller.key to afterMs }
    override fun waited(caller: ExternalDesk.Caller, ms: Long) { waited += caller.key to ms }
}

internal class NotingUploads : RemoteUploads {
    val calls: MutableList<String> = Collections.synchronizedList(ArrayList())
    private var next = 0
    override fun create(name: String, size: Long): String { calls += "create|$name|$size"; return "u${++next}" }
    override fun append(id: String, offset: Long, bytes: ByteArray): Long { calls += "append|$id|$offset|${bytes.size}"; return offset + bytes.size }
    override fun discard(id: String) { calls += "discard|$id" }
    override fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T = error("not used")
}

/** Fails the test when the server goes past the desk. */
internal val untouchedTasks: RemoteTasks = Proxy.newProxyInstance(RemoteTasks::class.java.classLoader, arrayOf(RemoteTasks::class.java)) { _, m, _ ->
    throw AssertionError("MCP must not touch tasks: ${m.name}")
} as RemoteTasks

internal class Answered(val http: HttpResponse) {
    val status get() = http.status
    val text get() = String(http.body, Charsets.UTF_8)
    val json: JsonObject by lazy { Json.parseToJsonElement(text).jsonObject }
    val result get() = json["result"]!!.jsonObject
    val code get() = json["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content?.toInt()
    val problem get() = json["error"]!!.jsonObject["message"]!!.jsonPrimitive.content
    val content: JsonArray get() = result["content"]!!.jsonArray
    val said get() = content[0].jsonObject["text"]!!.jsonPrimitive.content
    val isError get() = result["isError"]!!.jsonPrimitive.content == "true"
    val structured get() = result["structuredContent"]?.jsonObject
    fun field(name: String) = structured!![name]?.jsonPrimitive?.content
}

internal class Client(
    val server: ProtocolEndpoint, var desk: ExternalDesk?, val address: String = "127.0.0.1", val agent: String? = null,
    val owner: String? = "network", val grant: String? = null, val oauth: RemoteOAuth.ClientRef? = null,
) {
    val seen: MutableList<String?> = Collections.synchronizedList(ArrayList())

    fun raw(body: ByteArray, headers: Map<String, String> = emptyMap(), method: String = "POST", watch: ConnectionWatch? = null): Answered {
        val all = (mapOf("content-type" to "application/json") + (agent?.let { mapOf("user-agent" to it) } ?: emptyMap()) + headers.mapKeys { it.key.lowercase() })
            .filterValues { it != MISSING }
        val req = HttpRequest(method, "/mcp", all, body, InetAddress.getByName("127.0.0.1"), source = address,
            accessOwner = owner, accessClient = oauth, accessGrant = grant, watch = watch)
        return Answered(server.handle(req, RemoteTaskService(untouchedTasks), PhoneTools(), desk, "9.9") { seen += it })
    }

    fun post(body: String, headers: Map<String, String> = emptyMap(), watch: ConnectionWatch? = null) = raw(body.toByteArray(), headers, watch = watch)

    fun rpc(method: String, params: String = "{}", id: String = "1", headers: Map<String, String> = emptyMap()) =
        post("""{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}""", headers)

    fun tool(name: String, args: String = "{}", id: String = "1", watch: ConnectionWatch? = null) =
        post("""{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":{"name":"$name","arguments":$args}}""", watch = watch)

    fun hello(name: String) = rpc("initialize", """{"protocolVersion":"$V","capabilities":{},"clientInfo":{"name":${JsonPrimitive(name)},"version":"1"}}""")

    fun modern(method: String, params: String = "", id: String = "1", name: String? = "Desk App", version: String = MODERN, headers: Map<String, String> = emptyMap()): Answered {
        val client = name?.let { ""","${Protocol.META_CLIENT}":{"name":${JsonPrimitive(it)}}""" }.orEmpty()
        val meta = """"_meta":{"${Protocol.META_VERSION}":"$version","${Protocol.META_CAPABILITIES}":{}$client}"""
        return rpc(method, "{$meta${if (params.isEmpty()) "" else ",$params"}}", id, mapOf("mcp-protocol-version" to version, "mcp-method" to method) + headers)
    }

    companion object {
        /** Takes a header out of the request. */
        const val MISSING = "\u0000missing"
    }
}
