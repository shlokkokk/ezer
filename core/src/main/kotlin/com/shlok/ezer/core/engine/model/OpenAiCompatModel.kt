package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.OkHttpClient

/** The chat API of OpenAI, which most other services speak too, each in its own way. */
class OpenAiCompatModel(
    baseUrl: String, private val apiKey: String?, model: String, override val capabilities: Capabilities, http: OkHttpClient,
    reasoningField: String? = null, headers: Map<String, String> = emptyMap(), reasoningEffort: String? = null,
    private val keySupplier: (() -> String?)? = null, private val keyLedger: KeyLedger? = null, private val outside: Outside = Outside(),
) : StreamingChatModel {
    override val name: String = model
    private val address = "${baseUrl.trim().trimEnd('/')}/chat/completions"
    private val request = ChatRequest(model, capabilities, reasoningEffort, address, reasoningField)
    private val line = ModelLine(http, ModelProtocol.ChatCompletions, headers, ServiceErrors(model), outside) { checkedHeader("Authorization", "Bearer $it") }

    /** This service loses tool calls when it does not stream. */
    @Volatile private var onlyStreams = false

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = ask(system, messages, tools, null)

    override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
        ask(system, messages, tools, onText)

    private suspend fun ask(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        val talk = Talk(system, messages, tools, capabilities.vision, currentCoroutineContext()[OneToolCall] != null)
        val offered = tools.mapTo(HashSet()) { it.name }
        val conversation = line.conversation()
        val keys = Keys(apiKey, keySupplier, keyLedger)
        var stream = onText != null || onlyStreams
        var noStream = false
        while (true) {
            val body = request.body(talk, stream)
            lateinit var reader: ChatReply
            try {
                val reply = conversation.send(address, body, if (stream) ModelLine.STREAM else ModelLine.WHOLE, keys) {
                    ChatReply(address, offered, CallIds(messages, outside), Preview(outside, onText)).also { reader = it }
                }
                if (stream || noStream || !reader.lostCalls) return reply
                onlyStreams = true
                stream = true
            } catch (e: Refused) {
                when {
                    "max_tokens" in body && e.names("max_tokens") -> request.withMaxTokens = false
                    "parallel_tool_calls" in body && e.names("parallel_tool_calls") -> request.withParallelField = false
                    "stream_options" in body && e.names("stream_options") -> request.withStreamOptions = false
                    stream && !noStream && e.refusesStreams() -> { stream = false; noStream = true }
                    else -> throw e.error
                }
            }
        }
    }

    private fun Refused.refusesStreams() = names("stream", "streaming", "streams") && (text.param == "stream" || ErrorWords.REFUSES in text.words)
}
