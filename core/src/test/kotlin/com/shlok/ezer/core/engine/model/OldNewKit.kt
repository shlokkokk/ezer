package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.BearerToken
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.SingleToolCall
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import javax.net.ServerSocketFactory
import com.shlok.ezer.core.model.AnthropicModel as OldAnthropic
import com.shlok.ezer.core.model.GeminiModel as OldGemini
import com.shlok.ezer.core.model.OpenAiCompatModel as OldChat
import com.shlok.ezer.core.model.ResponsesModel as OldResponses

/** One question for both parts. */
internal class Case(
    val about: String, val service: Service, val answers: List<MockResponse>, val messages: List<Message> = hello, val tools: List<ToolSpec> = listOf(tap, back),
    val stream: Boolean = true, val single: Boolean = false, val system: String = "SYS", val options: Options = Options(),
)

/** What one part did: the requests it sent, the reply or error, and the last text it showed. */
internal data class Outcome(val sent: List<String>, val result: String, val shown: String?) {
    val requests get() = sent.size

    /** Only what is not the same in [other]. */
    fun unlike(other: Outcome): String {
        if (sent.size != other.sent.size) return "${sent.size} requests, $result, shown $shown"
        val request = sent.zip(other.sent).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a.commonPrefixWith(b).length.let { a.substring(maxOf(0, it - 60), minOf(a.length, it + 160)) } }
        return listOfNotNull(request, result.takeIf { it != other.result }, "shown $shown".takeIf { shown != other.shown }).joinToString(" | ")
    }
}

/** One server for both, so that addresses are the same too. */
internal class OldNewBench : AutoCloseable {
    private val sent = Collections.synchronizedList(ArrayList<RecordedRequest>())
    @Volatile private var answers = emptyList<MockResponse>()
    val server = MockWebServer().apply {
        // Without this each answer on a used connection waits 40 ms for the system.
        serverSocketFactory = object : ServerSocketFactory() {
            override fun createServerSocket() = object : ServerSocket() { override fun accept(): Socket = super.accept().apply { tcpNoDelay = true } }
            override fun createServerSocket(port: Int) = throw UnsupportedOperationException()
            override fun createServerSocket(port: Int, backlog: Int) = throw UnsupportedOperationException()
            override fun createServerSocket(port: Int, backlog: Int, address: InetAddress?) = throw UnsupportedOperationException()
        }
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = synchronized(sent) {
                sent += request
                answers[minOf(sent.size, answers.size) - 1].clone()
            }
        }
        start()
    }

    private fun old(service: Service, url: String, o: Options): StreamingChatModel = when (service) {
        Service.Chat -> OldChat(url, o.key, "m", o.caps, o.http, o.field, o.headers, o.effort, o.more, o.ledger)
        Service.Anthropic -> OldAnthropic(url, o.key, "m", o.caps, o.http, null, o.headers, o.effort, o.types, o.more, o.ledger)
        Service.Gemini -> OldGemini(url, o.key, "m", o.caps, o.http, o.headers, null, o.effort, o.more, o.ledger)
        Service.Responses -> OldResponses(url, BearerToken.fixed(o.key), "m", o.caps, o.http, o.plan, o.headers, o.effort, o.account, o.tier, o.more, o.ledger)
    }

    fun both(case: Case): Pair<Outcome, Outcome> {
        val url = server.url(case.service.base).toString()
        return run(case, old(case.service, url, case.options)) to run(case, case.service.model(url, case.options))
    }

    private fun run(case: Case, model: StreamingChatModel): Outcome {
        sent.clear()
        answers = case.answers
        var shown: String? = null
        val result = runCatching {
            runBlocking {
                val single = if (!case.single) kotlin.coroutines.EmptyCoroutineContext else if (model.javaClass.name.contains(".engine.")) OneToolCall else SingleToolCall()
                withContext(single) {
                    if (case.stream) model.completeStreaming(case.system, case.messages, case.tools) { shown = it } else model.complete(case.system, case.messages, case.tools)
                }
            }
        }
        return Outcome(sent.map(::write), result.fold(::write, ::write), shown)
    }

    /** The body stays the text it is: services cache by bytes. */
    private fun write(request: RecordedRequest) = request.requestLine + " " +
        request.headers.filter { it.first.lowercase() !in setOf("host", "content-length", "connection", "accept-encoding") }.sortedBy { it.first.lowercase() } + "\n" + request.body.clone().readUtf8()
        .let { if ("/v1beta/" in request.path!!) sorted(Json.parseToJsonElement(it)).toString() else it }

    /** Gemini has no cache that goes by bytes, so the order of its schema words is free. */
    private fun sorted(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.entries.sortedBy { it.key }.associate { it.key to sorted(it.value) })
        is JsonArray -> JsonArray(e.map(::sorted))
        else -> e
    }

    private fun write(reply: ModelReply) = reply.toString().replace(Regex("""ToolCall\(id=(gemini|leaked)[-_][^,]*"""), "ToolCall(id=$1#")

    override fun close() = server.shutdown()

    companion object {
        /** The message of a bad reply is free text. All else is checked by callers. */
        fun write(e: Throwable): String = when (e) {
            is ModelError.RateLimited -> "RateLimited ${e.retryAfterMs}"
            is ModelError.Server -> "Server ${e.status} ${e.detail}"
            is ModelError.ModelNotFound -> "ModelNotFound ${e.model} ${e.detail}"
            is ModelError.ModelNotAvailable -> "ModelNotAvailable ${e.model} ${e.status} ${e.detail}"
            is ModelError.BadResponse -> "BadResponse ${e.inStream}"
            is ModelError.ReasoningEffortRejected -> "ReasoningEffortRejected ${e.detail}"
            is ModelError.ServiceTierRejected -> "ServiceTierRejected ${e.detail}"
            is ModelError.ChatGptNotEligible -> "ChatGptNotEligible ${e.detail}"
            is ModelError.AccountPlanNotAllowed -> "AccountPlanNotAllowed ${e.account} ${e.detail}"
            is ModelError.Proxy -> "Proxy ${e.failure}"
            is ModelError -> e.javaClass.simpleName
            else -> e.toString()
        }
    }
}
