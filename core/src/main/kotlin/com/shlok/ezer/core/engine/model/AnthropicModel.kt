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

/** The Messages API of Anthropic and of services that copied it. */
class AnthropicModel(
    baseUrl: String = "https://api.anthropic.com", private val apiKey: String, model: String, override val capabilities: Capabilities, http: OkHttpClient,
    maxTokens: Int? = null, headers: Map<String, String> = emptyMap(), reasoningEffort: String? = null, thinkingTypes: List<String>? = null,
    private val keySupplier: (() -> String?)? = null, private val keyLedger: KeyLedger? = null, private val outside: Outside = Outside(),
) : StreamingChatModel {
    override val name: String = model
    private val address = "${baseUrl.trim().trimEnd('/').removeSuffix("/v1").trimEnd('/')}/v1/messages"
    private val request = AnthropicRequest(model, capabilities, maxTokens, reasoningEffort, thinkingTypes, address)
    private val line = ModelLine(http, ModelProtocol.Messages, headers + ("anthropic-version" to "2023-06-01"), ServiceErrors(model), outside) { checkedHeader("x-api-key", it) }

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = ask(system, messages, tools, null)

    override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
        ask(system, messages, tools, onText)

    private suspend fun ask(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        val talk = Talk(system, messages, tools, capabilities.vision, currentCoroutineContext()[OneToolCall] != null)
        val conversation = line.conversation()
        val keys = Keys(apiKey, keySupplier, keyLedger)
        while (true) {
            val body = request.body(talk, stream = onText != null)
            try {
                return conversation.send(address, body, null, keys) { AnthropicReply(address, CallIds(messages, outside), Preview(outside, onText)) }
            } catch (e: Refused) {
                when {
                    "tool_choice" in body && e.names("tool_choice", "disable_parallel_tool_use") -> request.withSingleCallField = false
                    // These thoughts are of no use any more, and the service checks them each time.
                    e.status == 400 && "bound to a different conversation" in e.text.words && request.sendsThoughts(body) -> request.withThoughts = false
                    else -> throw e.error
                }
            }
        }
    }
}
