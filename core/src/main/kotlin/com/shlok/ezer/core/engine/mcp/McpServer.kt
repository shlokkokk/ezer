package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.HttpRequest
import com.shlok.ezer.core.engine.remote.HttpResponse
import com.shlok.ezer.core.engine.remote.PhoneTools
import com.shlok.ezer.core.engine.remote.ProtocolEndpoint
import com.shlok.ezer.core.engine.remote.RelayClient
import com.shlok.ezer.core.engine.remote.RemoteTaskError
import com.shlok.ezer.core.engine.remote.RemoteTaskService
import com.shlok.ezer.core.engine.remote.RemoteToolError
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Ezer as a server for other AIs: takes one JSON-RPC message per HTTP request and gives one JSON answer.
 * One instance serves USB, Wi-Fi and remote access together, because an AI keeps its name across connections.
 * It blocks the calling thread until the answer is ready and may be used from many threads.
 *
 * [clock] counts milliseconds and must not jump. [onProblem] hears of errors whose text does not leave the phone.
 */
class McpServer(
    clock: () -> Long = { System.nanoTime() / 1_000_000 },
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onProblem: (Throwable) -> Unit = {},
) : ProtocolEndpoint {
    private val names = ClientNames()
    private val running = RunningCalls()
    private val tools = DeskTools(FileTool(), Waiting(clock, dispatcher))

    override val path: String = PATH

    /** An AI was removed on the phone. [identity] is the id of its token or sign-in, or the owner of the shared token. */
    fun forget(identity: String) = names.forget(identity)

    override fun rejected(status: Int, message: String, headers: Map<String, String>): HttpResponse =
        Replies.problem(RpcProblem(status, Protocol.INVALID_REQUEST, message, headers = headers), null)

    /** [service] and [phone] stay unused on purpose: another AI reaches the phone only through Ezer. */
    override fun handle(
        req: HttpRequest, service: RemoteTaskService, phone: PhoneTools, desk: ExternalDesk?, serverVersion: String, onClient: (String?) -> Unit,
    ): HttpResponse {
        var id: JsonPrimitive? = null
        return try {
            when (val message = RpcMessage.read(req)) {
                RpcMessage.Reply -> HttpResponse.empty(202)
                is RpcMessage.Notification -> { notified(req, message); onClient(null); HttpResponse.empty(202) }
                is RpcMessage.Request -> { id = message.id; answer(req, Checked.of(req, message), desk, serverVersion, onClient) }
            }
        } catch (p: RpcProblem) {
            Replies.problem(p, id)
        } catch (t: Throwable) {
            report(t)
            Replies.problem(RpcProblem(500, Protocol.INTERNAL_ERROR, "Internal error"), id)
        }
    }

    private fun notified(req: HttpRequest, message: RpcMessage.Notification) {
        if (message.method != Protocol.CANCELLED) return
        val id = message.params?.get("requestId") as? JsonPrimitive ?: return
        running.cancel(callOwnerOf(req), id, message.params["reason"].text().orEmpty())
    }

    private fun answer(http: HttpRequest, req: Checked, desk: ExternalDesk?, serverVersion: String, onClient: (String?) -> Unit): HttpResponse {
        req.clientName?.let { names.remember(http, it) }
        // Unknown requests of older clients do not count as activity.
        if (req.modern || req.method in OLDER_METHODS) onClient(req.clientName)
        val replies = Replies(serverVersion, if (http.watch == null) RelayClient.MAX_BODY else MAX_ANSWER)
        return when (req.method) {
            Protocol.INITIALIZE -> replies.result(req) {
                val asked = req.params["protocolVersion"].text()
                put("protocolVersion", asked?.takeIf { it in Protocol.OLDER } ?: Protocol.OLDER.first())
                introduce(desk)
                put("serverInfo", replies.serverInfo())
            }
            Protocol.PING -> replies.result(req) {}
            Protocol.LIST_TOOLS -> replies.result(req) { put("tools", if (desk == null) JsonArray(emptyList()) else ToolCatalog.definitions) }
            Protocol.CALL_TOOL -> callTool(http, req, desk, replies)
            Protocol.DISCOVER -> if (!req.modern) throw noSuchMethod(req) else replies.result(req) {
                put("supportedVersions", JsonArray(Protocol.SUPPORTED.map(::JsonPrimitive)))
                introduce(desk)
            }
            else -> throw noSuchMethod(req)
        }
    }

    private fun JsonObjectBuilder.introduce(desk: ExternalDesk?) {
        putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
        put("instructions", if (desk == null) ToolCatalog.NOT_READY else ToolCatalog.INSTRUCTIONS)
    }

    private fun callTool(http: HttpRequest, req: Checked, desk: ExternalDesk?, replies: Replies): HttpResponse {
        val name = req.params["name"].text() ?: throw wrongCall(req, "Missing tool name")
        if (desk == null || !ToolCatalog.has(name)) throw wrongCall(req, "Unknown tool: ${quoted(name)}")
        val args = req.params.given("arguments") ?: JsonObject(emptyMap())
        if (args !is JsonObject) throw wrongCall(req, "arguments must be an object")
        return running.track(callOwnerOf(http), req.id) { cancelled ->
            val call = ToolCall(names.caller(http, req.clientName), ownerOf(http), http.watch, cancelled)
            try {
                replies.tool(req, tools.call(desk, name, args, call))
            } catch (t: Throwable) {
                replies.toolError(req, explain(t))
            }
        }
    }

    /** One sentence for the other AI's model. What the desk refuses is meant for the user and passes unchanged. */
    private fun explain(t: Throwable): String = when (t) {
        is ExternalDesk.Refused, is RemoteTaskError, is RemoteToolError -> t.message ?: FAILED
        is StoppedWaiting -> if (t.end is End.Cancelled) CANCELLED else "The client stopped waiting."
        else -> { report(t); FAILED }
    }

    private fun report(t: Throwable) { runCatching { onProblem(t) } }

    private fun noSuchMethod(req: Checked) =
        RpcProblem(if (req.modern) 404 else 200, Protocol.METHOD_NOT_FOUND, "Method not found: ${quoted(req.method)}")

    private fun wrongCall(req: Checked, message: String) = RpcProblem(if (req.modern) 400 else 200, Protocol.INVALID_PARAMS, message)

    companion object {
        const val PATH = "/mcp"
        private const val MAX_ANSWER = 16 * 1024 * 1024
        private val OLDER_METHODS = setOf(Protocol.INITIALIZE, Protocol.PING, Protocol.LIST_TOOLS, Protocol.CALL_TOOL)
        private const val FAILED = "Ezer could not do that because of an error on the phone. Ask the user to check Ezer there before you try again."
        // Another window of the same app can hit the wrong call. Then this text still leads its model on.
        private const val CANCELLED = "The client cancelled this call. What was already sent goes on; ezer_read shows it."
    }
}
