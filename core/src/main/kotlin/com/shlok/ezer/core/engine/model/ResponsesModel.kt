package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.BearerToken
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.OpenAiServiceTier
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.OkHttpClient

/** The Responses API: with a key, with the plan of ChatGPT, or with the account named [accountLogin]. */
class ResponsesModel(
    baseUrl: String, private val token: BearerToken, model: String, override val capabilities: Capabilities, http: OkHttpClient,
    chatGptPlan: Boolean = false, headers: Map<String, String> = emptyMap(), reasoningEffort: String? = null, accountLogin: String? = null,
    serviceTier: OpenAiServiceTier? = null, private val keySupplier: (() -> String?)? = null, private val keyLedger: KeyLedger? = null,
    private val outside: Outside = Outside(),
) : StreamingChatModel {
    override val name: String = model
    private val address = "${baseUrl.trim().trimEnd('/')}/responses"
    private val request = ResponsesRequest(model, capabilities, reasoningEffort, serviceTier, chatGptPlan)
    private val line = ModelLine(http, ModelProtocol.Responses, headers, ResponsesErrors(model, chatGptPlan, accountLogin, serviceTier != null), outside) {
        checkedHeader("Authorization", "Bearer $it")
    }

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = ask(system, messages, tools, null)

    override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
        ask(system, messages, tools, onText)

    private suspend fun ask(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        val talk = Talk(system, messages, tools, capabilities.vision, currentCoroutineContext()[OneToolCall] != null)
        val conversation = line.conversation()
        var key = token.get(fresh = false)
        var renewed = false
        while (true) {
            val body = request.body(talk)
            try {
                return conversation.send(address, body, ModelLine.STREAM, Keys(key, keySupplier, keyLedger)) { ResponsesReply(CallIds(messages, outside), Preview(outside, onText)) }
            } catch (e: Refused) {
                when {
                    e.status == 401 && token.refreshable && !renewed -> {
                        renewed = true
                        key = token.get(fresh = true)
                    }
                    "include" in body && e.refusesInclude() -> request.withInclude = false
                    "parallel_tool_calls" in body && e.names("parallel_tool_calls") -> request.withParallelField = false
                    else -> throw e.error
                }
            }
        }
    }

    /** "include" is also a common word. */
    private fun Refused.refusesInclude() = names("reasoning.encrypted_content") || (names("include") && (text.param == "include" || INCLUDE_FIELD in text.words))

    private companion object {
        val INCLUDE_FIELD = Regex("""['"`]include['"`]|(?:parameter|field|argument)s?:? include\b""")
    }
}
