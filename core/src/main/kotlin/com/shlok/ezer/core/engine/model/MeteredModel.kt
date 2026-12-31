package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext

/**
 * Counts every call of this model for [sink] and for the counters in the coroutine context. [beforeCall] runs before each call and may
 * throw to forbid it. [beforeRetry] runs before each further HTTP request of a call, with the number of those already sent.
 */
fun ChatModel.metered(source: UsageSource, sink: UsageSink, beforeRetry: (UsageSource, Int) -> Unit = { _, _ -> }, beforeCall: (UsageSource) -> Unit = {}): ChatModel {
    val meter = CallMeter(source, sink, beforeRetry, beforeCall)
    return if (this is StreamingChatModel) StreamingMetered(this, meter) else Metered(this, meter)
}

private open class Metered(private val model: ChatModel, protected val meter: CallMeter) : ChatModel by model {
    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        meter.count({ TokenEstimate.of(system) + TokenEstimate.of(messages) + tools.sumOf(::toolTokens) }, { model.name }, model.capabilities.contextTokens, system, messages, tools) { model.complete(system, messages, tools) }
}

private class StreamingMetered(private val streaming: StreamingChatModel, meter: CallMeter) : Metered(streaming, meter), StreamingChatModel {
    override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
        meter.count({ TokenEstimate.of(system) + TokenEstimate.of(messages) + tools.sumOf(::toolTokens) }, { streaming.name }, streaming.capabilities.contextTokens, system, messages, tools) {
            streaming.completeStreaming(system, messages, tools, onText)
        }
}

internal fun toolTokens(tool: ToolSpec) = TokenEstimate.of(tool.name + tool.description + tool.parametersJsonSchema)

/** Counts the calls of one model. */
private class CallMeter(private val source: UsageSource, private val sink: UsageSink, private val beforeRetry: (UsageSource, Int) -> Unit, private val beforeCall: (UsageSource) -> Unit) {
    suspend fun count(
        asked: () -> Int, name: () -> String, window: Int, system: String, messages: List<Message>, tools: List<ToolSpec>, call: suspend () -> ModelReply,
    ): ModelReply {
        val context = currentCoroutineContext()
        val tally = context[RunUsageTally]
        val meter = context[ConversationMeter]
        beforeCall(source)
        tally?.check()
        val watch = CountingWatch(context[RequestWatch]) { sent ->
            beforeRetry(source, sent)
            tally?.check()
        }
        context[ConversationMeter.MainRequest]?.let { main -> quietly { meter?.request(compositionOf(name(), main.step, window, system, tools, messages)) } }
        var reply: ModelReply? = null
        try {
            return withContext(watch) { call() }.also { reply = it }
        } finally {
            val requests = if (reply == null) watch.sent else maxOf(watch.sent, 1)
            if (requests > 0) {
                val usage = reply?.usage
                quietly { sink.record(source, usage, requests) }
                quietly { meter?.record(usage, requests) }
                quietly { tally?.add(usage, requests) }
                quietly { tally?.cost?.add(source, usage) }
                // A silent service or a broken answer was paid too.
                if (usage == null && (reply != null || watch.answering)) tally?.guess(asked() + (reply?.parts?.sumOf(TokenEstimate::of) ?: 0))
            }
        }
    }
}

/** Counting must never break what is counted. */
internal inline fun quietly(count: () -> Unit) {
    try { count() } catch (e: Exception) { }
}

/** Counts the requests of one call and lets the other watcher see them too. */
internal class CountingWatch(private val outer: RequestWatch?, private val beforeAgain: (sent: Int) -> Unit = {}) : RequestWatch() {
    @Volatile var sent = 0
        private set

    /** The service took the last request and began to answer. */
    @Volatile var answering = false
        private set

    override fun sending(attempt: Int, protocol: ModelProtocol, host: String, body: JsonObject) {
        if (sent > 0) beforeAgain(sent)
        outer?.sending(attempt, protocol, host, body)
        answering = false
        sent++
    }

    override fun answered(status: Int) {
        answering = status in 200..299
        outer?.answered(status)
    }

    override fun received(data: String) { outer?.received(data) }
    override fun refused(text: String) { outer?.refused(text) }
    override fun moved() { outer?.moved() }
}

/** Everything that uses tokens without being a chat reports here: decisions, for example. */
internal suspend fun countElsewhere(usage: Usage?, requests: Int, asked: Int) {
    val context: CoroutineContext = currentCoroutineContext()
    quietly { context[ConversationMeter]?.record(usage, requests) }
    quietly { context[RunUsageTally]?.let { it.add(usage, requests); if (usage == null) it.guess(asked) } }
}
