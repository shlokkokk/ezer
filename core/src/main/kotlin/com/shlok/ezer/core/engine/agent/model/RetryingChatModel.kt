package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.CancellationException

/** Asks one model and hands its text on as it comes, also when the model gives it only at the end. */
internal suspend fun ChatModel.ask(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
    if (onText == null) return complete(system, messages, tools)
    if (this is StreamingChatModel) return completeStreaming(system, messages, tools, onText)
    val reply = complete(system, messages, tools)
    reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.let { if (it.isNotEmpty()) onText(it) }
    return reply
}

/** A model with its backups, for everything outside of a task. A short trouble is waited for, a lasting one leads to the next model. */
class RetryingChatModel(private val models: List<ChatModel>, private val retry: RetryPolicy = RetryPolicy()) : StreamingChatModel {
    init { require(models.isNotEmpty()) { "RetryingChatModel requires at least one model" } }

    override val name: String get() = models.first().name
    override val capabilities: Capabilities get() = models.first().capabilities

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = Request(system, messages, tools, null).send()

    override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
        Request(system, messages, tools, onText).send()

    private inner class Request(val system: String, val messages: List<Message>, val tools: List<ToolSpec>, val onText: ((String) -> Unit)?) {
        private var waited = 0L

        suspend fun send(): ModelReply {
            // One that rests for long comes last, when no other has answered.
            val (resting, ready) = models.indices.partition { i -> ModelRetry.skipCooling(models[i].name, models.drop(i + 1).map { it.name }) }
            var failed: Exception? = null
            for (group in listOf(ready, resting)) for (i in group) {
                try {
                    return ask(i)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed = e
                    if (!leadsOn(e)) break
                }
            }
            throw checkNotNull(failed)
        }

        private suspend fun ask(i: Int): ModelReply {
            val model = models[i]
            val view = if (i == 0) messages else stripForeignPrivate(messages)
            val tries = ModelRetry(retry, hasNext = i < models.lastIndex)
            while (true) {
                try {
                    ModelRetry.beforeSend(model.name)
                    return model.ask(system, view, tools, onText).also { ModelRetry.succeeded(model.name) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // What was shown of the broken answer goes away again.
                    onText?.invoke("")
                    val error = e as? ModelError ?: throw e
                    val wait = tries.waitAfter(error, model.name, waited) ?: throw e
                    waited += wait
                    tries.pause(error, wait)
                }
            }
        }

        private fun leadsOn(e: Exception) = FailoverPolicy.canFailover(e) || e is ModelError.GroupExhausted || e is ModelError.GroupUnavailable
    }
}
