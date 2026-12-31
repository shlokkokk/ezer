package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.engine.agent.context.CompactionPolicy
import com.shlok.ezer.core.engine.agent.context.CompactionState
import com.shlok.ezer.core.engine.agent.context.Compressed
import com.shlok.ezer.core.engine.agent.context.ContextCompressor
import com.shlok.ezer.core.engine.agent.context.ContextRecovery
import com.shlok.ezer.core.engine.agent.context.UsageMeter
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.run.record.RunEvent
import java.util.IdentityHashMap

/** Makes the history of a task fit each model it is sent to. Every model has its own window and counts tokens in its own way. */
internal class RequestFit(private val tools: ToolDispatcher, private val emit: (RunEvent) -> Unit, private val now: () -> Long) {
    private inner class Of(model: ChatModel) {
        val compressor = model.capabilities.let {
            ContextCompressor(tools.index, diffScreens = tools.inlineScreen, triggerOverride = it.compactionTriggerTokens, foldEvery = it.compactionEveryRounds, maxOutput = it.maxOutputTokens)
        }
        var state = CompactionState()
        var overhead: Int? = null
    }

    private val models = IdentityHashMap<ChatModel, Of>()
    private val counted = IdentityHashMap<Message, Pair<ChatModel, UsageMeter.Anchor>>()
    private fun of(model: ChatModel) = models.getOrPut(model) { Of(model) }

    /** A new task. What was learned about how a model counts stays. */
    fun reset() {
        counted.clear()
        models.values.forEach { it.compressor.forget(); it.state = CompactionState(); it.overhead = null }
    }

    /** What the server counted for an answer that is now part of the history. */
    fun noteReply(m: Message, used: ChatModel, usage: Usage?) {
        val overhead = models[used]?.overhead
        if (usage != null && overhead != null) counted[m] = used to UsageMeter.Anchor(usage, overhead)
    }

    /** One request to one model, until it is answered or given up. [overhead]: the estimate for the system prompt and the tools. */
    inner class Request(private val model: ChatModel, private val history: List<Message>, private val overhead: Int) {
        private val of = of(model)
        private val window = model.capabilities.contextTokens
        private var estimate = 0
        private var tooLongBefore = false
        private var cutForLength = false

        /** For the trace: why this is not simply the last request and what came after it. */
        var change: String? = null
            private set

        fun messages(): List<Message> {
            val before = ContextRecovery.ensure(history, of.compressor.current(history, window))
            val tokens = UsageMeter.of(before, overhead, of.compressor.scale) { m -> counted[m]?.takeIf { it.first === model }?.second }
            val made: Compressed = of.compressor.compress(history, window, tokens, of.state.aggressive, overhead, model.capabilities.maxImages)
            if (made.rewritten) counted.clear()
            val sent = ContextRecovery.ensure(history, made.messages)
            estimate = if (sent === made.messages) made.estimate else TokenEstimate.of(sent)
            val (next, tell) = CompactionPolicy.sent(of.state, made.foldedSteps)
            of.state = next
            if (tell) emit(RunEvent.Compressed(now(), made.foldedSteps))
            change = when {
                cutForLength -> "overflow_compaction folded=${made.foldedSteps}"
                made.rewritten && before != sent -> "history_rewritten folded=${made.foldedSteps}"
                else -> null
            }
            cutForLength = false
            return sent
        }

        fun answered(usage: Usage?) {
            of.overhead = overhead
            if (usage != null) of.compressor.calibrate(estimate + overhead, usage.inputTokens)
        }

        /** The model said it is too long. False when it was made shorter before already, or cannot be. */
        fun tooLong(): Boolean {
            val (next, again) = CompactionPolicy.overflow(of.state, tooLongBefore) { of.compressor.overflow(history, window, overhead) }
            of.state = next
            tooLongBefore = true
            if (again) { counted.clear(); cutForLength = true }
            return again
        }
    }
}
