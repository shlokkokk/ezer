package com.shlok.ezer.walk

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList

/** An AI service on this computer that follows a script: what it says to a wish, and which tools it uses before. */
internal class FakeAi {
    class Move(val tool: String, val args: JsonObject)
    class Scene(val wish: String, val name: String, val moves: List<Move>, val answer: String, val refuse: Int? = null)

    private val server = MockWebServer()
    val scenes = ArrayList<Scene>()

    /** One line for each request, to see afterwards what the app asked for. */
    val log = CopyOnWriteArrayList<String>()
    val url: String get() = server.url("/v1").toString()

    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path.orEmpty().endsWith("/models") -> json("""{"data":[{"id":"made-up-large"},{"id":"made-up-small"}]}""")
                request.path.orEmpty().endsWith("/chat/completions") -> chat(Json.parseToJsonElement(request.body.readUtf8()).jsonObject)
                else -> MockResponse().setResponseCode(404).also { log += "?? ${request.path}" }
            }
        }
        server.start()
    }

    fun stop() = server.shutdown()

    private fun chat(body: JsonObject): MockResponse {
        val messages = body["messages"] as? JsonArray ?: JsonArray(emptyList())
        val tools = (body["tools"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("function") as? JsonObject)?.text("name") }
        val all = messages.joinToString("\n") { words((it as? JsonObject)?.get("content")) }
        val scene = scenes.lastOrNull { it.wish in all }
        // The chat in front starts the task; the task itself starts with the move after that.
        val inTask = tools.isNotEmpty() && "dispatch_task" !in tools
        scene?.refuse?.let { code ->
            log += "refused with $code"
            return json("""{"error":{"message":"Incorrect API key provided","type":"invalid_request_error"}}""").setResponseCode(code)
        }
        val done = messages.count { (it as? JsonObject)?.text("role") == "tool" } + if (inTask) 1 else 0
        val move = scene?.moves?.getOrNull(done)?.takeIf { it.tool in tools }
        log += "messages=${messages.size} tools=${tools.size} done=$done wish=${scene?.wish} -> ${move?.tool ?: "answer"}" +
            (scene?.moves?.getOrNull(done)?.takeIf { it.tool !in tools }?.let { " (no tool ${it.tool} in ${tools.take(60)})" } ?: "")
        messages.filter { (it as? JsonObject)?.text("role") == "tool" }.takeLast(1).forEach { log += "   tool said: ${words((it as JsonObject)["content"]).take(500)}" }
        val message = buildJsonObject {
            put("role", "assistant")
            val naming = tools.isEmpty() && "<message>" in all
            if (move == null) put("content", if (naming) scene?.name ?: "New chat" else scene?.answer ?: "Done.")
            else put("tool_calls", buildJsonArray { add(buildJsonObject {
                put("index", 0); put("id", "call_$done"); put("type", "function")
                putJsonObject("function") { put("name", move.tool); put("arguments", move.args.toString()) }
            }) })
        }
        val usage = buildJsonObject { put("prompt_tokens", 4210); put("completion_tokens", 96); put("total_tokens", 4306) }
        val end = if (move == null) "stop" else "tool_calls"
        fun part(key: String, value: JsonObject, finish: String?) = buildJsonObject {
            put("id", "x"); put("model", "made-up-large")
            put("choices", buildJsonArray { add(buildJsonObject { put("index", 0); put(key, value); put("finish_reason", finish?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull) }) })
            if (finish != null) put("usage", usage)
        }
        if (body.text("stream") != "true") return json(part("message", message, end).toString())
        return MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: ${part("delta", message, null)}\n\ndata: ${part("delta", buildJsonObject { }, end)}\n\ndata: [DONE]\n\n")
    }

    private fun json(text: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(text)
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun words(e: JsonElement?): String = when (e) {
        is JsonPrimitive -> e.contentOrNull.orEmpty()
        is JsonArray -> e.joinToString(" ") { words((it as? JsonObject)?.get("text")) }
        else -> ""
    }
}
