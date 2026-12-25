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

/** The Gemini API of Google. */
class GeminiModel(
    baseUrl: String = "https://generativelanguage.googleapis.com", private val apiKey: String, model: String, override val capabilities: Capabilities,
    http: OkHttpClient, headers: Map<String, String> = emptyMap(), maxOutputTokens: Int? = null, reasoningEffort: String? = null,
    private val keySupplier: (() -> String?)? = null, private val keyLedger: KeyLedger? = null, private val outside: Outside = Outside(),
) : StreamingChatModel {
    override val name: String = model
    private val address = "${baseUrl.trim().trimEnd('/').removeSuffix("/v1beta").trimEnd('/')}/v1beta/models/${model.removePrefix("models/")}"
    private val request = GeminiRequest(capabilities, maxOutputTokens, reasoningEffort)
    private val line = ModelLine(http, ModelProtocol.GenerateContent, headers, ServiceErrors(model), outside) { checkedHeader("x-goog-api-key", it) }

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        ask("$address:generateContent", system, messages, tools, null)

    override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
        ask("$address:streamGenerateContent?alt=sse", system, messages, tools, onText)

    private suspend fun ask(url: String, system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        // The service has no field for "only one call".
        val body = request.body(Talk(system, messages, tools, capabilities.vision, oneCall = false))
        try {
            return line.conversation().send(url, body, null, Keys(apiKey, keySupplier, keyLedger)) { GeminiReply(CallIds(messages, outside), Preview(outside, onText)) }
        } catch (e: Refused) {
            throw e.error
        }
    }
}
