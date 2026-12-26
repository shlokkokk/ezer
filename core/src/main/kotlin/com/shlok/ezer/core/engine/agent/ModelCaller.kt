package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

data class CallResult(
    val reply: ModelReply,
    val model: ChatModel,
    val role: ModelRole,
    val retryWaitMs: Long = 0L,
    val latencyMs: Long = 0L,
)

class ModelCaller(
    private val main: ChatModel,
    private val fallbacks: List<ChatModel> = emptyList(),
    private val router: ModelRouter? = null,
    private val pool: GroupPool? = null,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val rateLimits: RateLimitGovernor = RateLimitGovernor(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val jitter: () -> Double = { 0.5 },
) {
    private var lastProducer: ChatModel? = null
    private var totalWaitMs: Long = 0L
    private val producers = java.util.IdentityHashMap<Message, ChatModel>()

    var calibrationScale: Double? = null
        private set
    private var lastEstimate: Int = 0

    fun reset() {
        lastProducer = null
        totalWaitMs = 0L
        producers.clear()
        calibrationScale = null
        lastEstimate = 0
    }

    fun noteReply(message: Message, estimatedInputTokens: Int, usage: Usage?, producer: ChatModel? = lastProducer) {
        if (producer != null) {
            producers[message] = producer
        }
        if (usage != null && usage.inputTokens > 0 && estimatedInputTokens > 0) {
            calibrationScale = TokenEstimate.calibrated(calibrationScale, estimatedInputTokens, usage.inputTokens)
        }
        lastEstimate = estimatedInputTokens
    }

    /**
     * Strips provider-private [Part.Thinking] and [Part.ToolCall.opaque] per message,
     * only for messages whose recorded producer does not belong to [target]'s pool.
     */
    fun viewFor(target: ChatModel, messages: List<Message>): List<Message> {
        if (producers.isEmpty()) return messages
        var anyChanged = false
        val out = messages.map { msg ->
            val producer = producers[msg] ?: return@map msg
            if (ForeignPrivate.belongsToPool(pool, target, producer)) {
                msg
            } else {
                val stripped = ForeignPrivate.stripForeignPrivate(listOf(msg)).first()
                if (stripped !== msg) anyChanged = true
                stripped
            }
        }
        return if (anyChanged) out else messages
    }

    suspend fun routed(
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        ctx: StepContext,
        needsMainForCall: (Part.ToolCall) -> Boolean = { false },
        onText: ((String) -> Unit)? = null,
        onOverflow: ((List<Message>) -> List<Message>?)? = null,
    ): CallResult {
        val chosenRole = router?.pick(ctx) ?: ModelRole.Main
        if (chosenRole == ModelRole.Light && router != null) {
            val lightModel = router.modelFor(ModelRole.Light)
            try {
                val res = attemptMember(
                    model = lightModel,
                    system = system,
                    messages = viewFor(lightModel, messages),
                    tools = tools,
                    policy = RetryPolicy.NONE,
                    role = ModelRole.Light,
                    failoverRateLimit = false,
                    onText = onText,
                    onOverflow = onOverflow,
                )
                val actionCall = res.reply.parts.filterIsInstance<Part.ToolCall>().firstOrNull()
                if (actionCall != null && !needsMainForCall(actionCall)) {
                    return res
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Fall back to main model on light failure
            }
        }
        return askRouted(system, messages, tools, onText = onText, onOverflow = onOverflow)
    }

    suspend fun askRouted(
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        onText: ((String) -> Unit)? = null,
        onOverflow: ((List<Message>) -> List<Message>?)? = null,
    ): CallResult {
        val candidates = listOf(main) + fallbacks
        val effectiveRetries = if (candidates.size > 1) minOf(retryPolicy.maxRetries, 1) else retryPolicy.maxRetries
        val memberPolicy = retryPolicy.copy(maxRetries = effectiveRetries)
        val hasFailover = candidates.size > 1
        val errors = mutableListOf<Pair<String, ModelError>>()

        for (i in candidates.indices) {
            val candidate = candidates[i]
            val key = providerKey(candidate)
            val remaining = rateLimits.waitRemainingMs(key)
            val hasUntried = i < candidates.lastIndex
            if (hasUntried && remaining > RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS) {
                continue
            }

            try {
                return attemptMember(
                    model = candidate,
                    system = system,
                    messages = viewFor(candidate, messages),
                    tools = tools,
                    policy = memberPolicy,
                    role = ModelRole.Main,
                    failoverRateLimit = hasFailover,
                    onText = onText,
                    onOverflow = onOverflow,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: ModelError) {
                if (e is ModelError.TaskLimitReached || e is ModelError.ProactiveBudgetExceeded) throw e
                errors += (candidate.name.ifEmpty { "model#$i" }) to e
                if (!FailoverPolicy.canFailover(e) || i == candidates.lastIndex) {
                    if (errors.size > 1) {
                        throw ModelError.ChainFailed(errors.first().second, errors)
                    }
                    throw e
                }
            }
        }
        throw ModelError.ChainFailed(errors.first().second, errors)
    }

    internal suspend fun attemptMember(
        model: ChatModel,
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        policy: RetryPolicy,
        role: ModelRole,
        failoverRateLimit: Boolean,
        onText: ((String) -> Unit)? = null,
        onOverflow: ((List<Message>) -> List<Message>?)? = null,
    ): CallResult {
        val key = providerKey(model)
        var currentMessages = messages
        var overflowRetried = false
        var retries = 0
        var memberWaitMs = 0L

        while (true) {
            val start = clock()
            try {
                val reply = if (onText != null && model is StreamingChatModel) {
                    model.completeStreaming(system, currentMessages, tools, onText)
                } else {
                    model.complete(system, currentMessages, tools)
                }
                val latency = (clock() - start).coerceAtLeast(0L)
                lastProducer = model
                rateLimits.recordSuccess(key)
                return CallResult(reply, model, role, retryWaitMs = memberWaitMs, latencyMs = latency)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ModelError.ContextTooLong) {
                if (!overflowRetried && onOverflow != null) {
                    val shrunk = onOverflow(currentMessages)
                    if (shrunk != null && TokenEstimate.of(shrunk) < TokenEstimate.of(currentMessages)) {
                        overflowRetried = true
                        currentMessages = shrunk
                        continue
                    }
                }
                throw e
            } catch (e: ModelError) {
                if (e is ModelError.RateLimited) {
                    val wait = rateLimits.recordRateLimit(key, e.retryAfterMs)
                    if (failoverRateLimit) {
                        if (retries >= RATE_LIMIT_FAILOVER_RETRIES || wait > RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS) {
                            throw e
                        }
                    }
                    val retryDelay = ModelRetry.delayMs(e, retries, policy, jitter()) ?: throw e
                    val actualWait = maxOf(wait, retryDelay)
                    val remainingBudget = (policy.taskWaitBudgetMs - totalWaitMs).coerceAtLeast(0L)
                    if (actualWait > remainingBudget) throw e
                    retries++
                    memberWaitMs += actualWait
                    totalWaitMs += actualWait
                    sleep(actualWait)
                    continue
                }
                val wait = ModelRetry.delayMs(e, retries, policy, jitter()) ?: throw e
                if (totalWaitMs + wait > policy.taskWaitBudgetMs) throw e
                retries++
                memberWaitMs += wait
                totalWaitMs += wait
                sleep(wait)
            }
        }
    }

    private fun providerKey(model: ChatModel): String =
        model.name.ifBlank { model::class.simpleName ?: "default" }

    companion object {
        const val RATE_LIMIT_FAILOVER_RETRIES = 1
        const val RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS = 5_000L
        const val TASK_WAIT_BUDGET_MS = 5 * 60_000L
    }
}
