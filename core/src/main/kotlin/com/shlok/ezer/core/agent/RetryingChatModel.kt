package com.shlok.ezer.core.agent

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.CancellationException

class RetryingChatModel(
    private val models: List<ChatModel>,
    private val retry: RetryPolicy = RetryPolicy(),
) : StreamingChatModel {
    init {
        require(models.isNotEmpty()) { "RetryingChatModel requires at least one model" }
    }

    override val capabilities: Capabilities
        get() = models.first().capabilities

    override val name: String
        get() = models.first().name

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        attempt(system, messages, tools, onText = null)

    override suspend fun completeStreaming(
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): ModelReply = attempt(system, messages, tools, onText)

    private suspend fun attempt(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        var waited = 0L
        suspend fun ask(index: Int): ModelReply {
            val model = models[index]
            val view = if (index == 0) messages else stripForeignPrivate(messages)
            val again = ModelRetry(retry, hasNext = index < models.lastIndex)
            while (true) {
                try {
                    ModelRetry.beforeSend(model.name)
                    return send(model, system, view, tools, onText).also { ModelRetry.succeeded(model.name) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onText?.invoke("")
                    val wait = (e as? ModelError)?.let { again.waitAfter(it, model.name, waited) } ?: throw e
                    waited += wait
                    again.pause(e as ModelError, wait)
                }
            }
        }
        var last: Throwable? = null
        val skipped = ArrayList<Int>()
        for (index in models.indices) {
            if (ModelRetry.skipCooling(models[index].name, models.drop(index + 1).map { it.name })) {
                skipped += index
                continue
            }
            try {
                return ask(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (index == models.lastIndex || !canFailover(e)) break
            }
        }
        for (index in skipped) {
            try {
                return ask(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (!canFailover(e)) break
            }
        }
        throw last ?: IllegalStateException("RetryingChatModel has no models")
    }

    private suspend fun send(model: ChatModel, system: String, view: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply =
        if (onText != null && model is StreamingChatModel) {
            model.completeStreaming(system, view, tools, onText)
        } else {
            model.complete(system, view, tools).also { r ->
                if (onText != null) {
                    r.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                        .takeIf { it.isNotEmpty() }?.let(onText)
                }
            }
        }

    private fun canFailover(e: Throwable): Boolean =
        FailoverPolicy.canFailover(e) ||
            e is ModelError.GroupExhausted ||
            e is ModelError.GroupUnavailable
}
