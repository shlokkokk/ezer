package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.engine.action.ConfirmDecision
import com.shlok.ezer.core.engine.agent.context.ScreenElementTable
import com.shlok.ezer.core.engine.agent.context.jsonObjectIn
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.agent.loop.firstActionCall
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.core.engine.model.OneToolCall
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.run.trace.RunTrace
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.parseArgs
import java.util.IdentityHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Gets an answer for each step. A small model may take easy steps. When the main one fails, it is asked again, then the others of its group,
 * then the user's backup models one after the other. A task stays with the one that worked.
 */
internal class ModelCaller(
    private val model: ChatModel,
    private val tools: ToolDispatcher,
    private val router: ModelRouter?,
    private val flags: SpeedFlags,
    private val retry: RetryPolicy,
    private val emit: (RunEvent) -> Unit,
    private val now: () -> Long,
    private val trace: RunTrace? = null,
    fallbacks: List<ChatModel> = emptyList(),
    /** Whether the task waits because the limit of the model is reached. */
    private val busy: (Boolean) -> Unit = {},
) {
    private val fit = RequestFit(tools, emit, now)
    private var chain = Chain(listOf(model) + fallbacks)
    private var waitedInTask = 0L

    /** Which model wrote which answer. */
    private val authors = IdentityHashMap<Message, ChatModel>()

    var systemPrompt: String = ""

    /** Fills in what must not be kept anywhere, right before sending. */
    var promptTransform: (suspend (String) -> String)? = null

    /** The one that answered last, never a small one. */
    var lastMainUsed: ChatModel = model
        private set

    /** How long the last answer was put off by failed tries before it. */
    var lastRetryWaitMs = 0L
        private set

    fun reset(prompt: String) {
        systemPrompt = prompt
        waitedInTask = 0
        chain = Chain(chain.models)
        lastMainUsed = model
        authors.clear()
        fit.reset()
    }

    fun noteReply(m: Message, used: ChatModel, usage: Usage?) {
        if (m.role == Role.Assistant) authors[m] = used
        fit.noteReply(m, used, usage)
    }

    val recordRoles: Boolean get() = flags.lightSteps && router != null
    fun roleOf(m: ChatModel) = if (router?.isLight(m) == true) ROLE_LIGHT else ROLE_MAIN
    fun groupOf(m: ChatModel): String? = router?.groupOf(m) ?: model.asPool().takeIf { it === m || it.owns(m) }?.groupName

    /** The answer for a step, from the small model where that is good enough. [restarted]: from when the time of the answer counts, if it was asked in vain. */
    suspend fun routed(
        history: List<Message>, specs: List<ToolSpec>, track: StepTrack, step: Int, restarted: (Long) -> Unit, onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        val router = router?.takeIf { flags.lightSteps && it.active }
        val images = history.any { m -> m.parts.any { it is Part.Image } }
        val small = router?.pick(track.context(step, images).copy(userSpoke = userSpoke(history)))?.takeIf(router::isLight)
        if (router == null || small == null) return askRouted(history, specs, step, onText = onText)

        val asked = now()
        val answer = try {
            fromPool(history, specs, small.asPool(), RetryPolicy.NONE, step, onText, hasNext = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (willFailAgain(e)) router.disable()
            null
        }
        val call = answer?.first?.parts?.firstActionCall()
        if (answer != null && call != null && !forMain(call)) return answer

        router.noteTrouble()
        val said = answer?.first?.parts.orEmpty().filterIsInstance<Part.Text>().joinToString("") { it.text }.trim()
        val usage = answer?.first?.usage
        emit(RunEvent.ModelReply(
            now(), step, RunEvent.clip(Redactor.text(said)), call?.name, call?.let { Redactor.args(tools.verb(it.name), it.argsJson, secretField = true) },
            usage?.inputTokens, usage?.outputTokens, usage?.cachedInputTokens, now() - asked, (answer?.second ?: small).name, ROLE_LIGHT_REJECTED, group = router.groupOf(small),
        ))
        emit(RunEvent.State(now(), "light_to_main", call?.name ?: if (answer == null) "light_error" else "no_tool"))
        onText?.invoke("")
        restarted(now())
        return askRouted(history, specs, step, onText = onText)
    }

    private fun userSpoke(history: List<Message>): Boolean {
        val answered = history.indexOfLast { it.role == Role.Assistant }
        return answered >= 0 && history.drop(answered + 1).any { it.author == Author.User }
    }

    private fun forMain(call: Part.ToolCall): Boolean =
        ModelRouter.mainOnly(call.name, tools.verb(call.name)) || ConfirmDecision.mayBeIrreversible(tools, call.name, parseArgs(call.argsJson))

    /** Nothing of this gets better within a task. */
    private fun willFailAgain(e: Exception): Boolean = when (e) {
        is ModelError.Server -> e.status in 400..499
        is ModelError.Auth, is ModelError.IllegalHeader, is ModelError.QuotaExceeded, is ModelError.SignInExpired, is ModelError.AccountPlanNotAllowed,
        is ModelError.ChatGptLimitReached, is ModelError.ChatGptNotEligible, is ModelError.ModelNotFound, is ModelError.ModelNotAvailable, is ModelError.ToolsUnsupported,
        is ModelError.GroupUnavailable, is ModelError.GroupExhausted -> true
        else -> false
    }

    suspend fun ask(history: List<Message>, specs: List<ToolSpec>, step: Int, using: ChatModel = model, onText: ((String) -> Unit)? = null): ModelReply =
        askRouted(history, specs, step, using, onText).first

    /** Another model than the main one is asked by itself, without the backup models. */
    suspend fun askRouted(
        history: List<Message>, specs: List<ToolSpec>, step: Int, using: ChatModel = model, onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        if (using !== model) return fromPool(history, specs, using.asPool(), retry, step, onText, hasNext = false)
        while (true) {
            val at = chain.current
            val free = chain.passOverBusy()
            if (free != null) { switched(at, free, "cooling"); continue }
            try {
                return fromPool(history, specs, at.asPool(), retry, step, onText, chain.hasNext).also { lastMainUsed = it.second }
            } catch (e: ModelError) {
                val next = chain.after(e) ?: throw chain.failure(e)
                onText?.invoke("")
                switched(at, next, RetryPolicy.label(e))
            }
        }
    }

    private fun switched(from: ChatModel, to: ChatModel, why: String) = emit(RunEvent.State(now(), "model_switch", "${from.name} -> ${to.name} $why"))

    /** The main model and its backups, and what came of each in this task. */
    private class Chain(val models: List<ChatModel>) {
        private var at = 0
        private val errors = LinkedHashMap<Int, ModelError>()
        private val passed = ArrayList<Int>()

        val current: ChatModel get() = models[at]
        val hasNext: Boolean get() = at < models.lastIndex

        /** Goes on at once when this one is known to be busy for long and a later one is not. It may still get its turn when all others fail. */
        fun passOverBusy(): ChatModel? {
            val later = (at + 1..models.lastIndex).filter { it !in errors }
            if (!ModelRetry.skipCooling(current.name, later.map { models[it].name })) return null
            passed += at
            at = later.first()
            return current
        }

        fun after(e: ModelError): ChatModel? {
            errors.putIfAbsent(at, e)
            val next = Failover.nextIndex(e, at, models.size) ?: passed.firstOrNull()?.takeIf { Failover.nextIndex(e, it - 1, it + 1) != null } ?: return null
            passed.remove(next)
            at = next
            return current
        }

        /** After several failed, the user hears about the one they chose. */
        fun failure(e: ModelError): ModelError =
            if (errors.size < 2 || e is ModelError.TaskLimitReached) e else ModelError.ChainFailed(errors[0] ?: e, errors.map { (i, error) -> models[i].name to error })
    }

    /** When the first try of a step was sent. */
    private class Since { var ms: Long? = null }

    private suspend fun fromPool(
        history: List<Message>, specs: List<ToolSpec>, pool: ModelPool, policy: RetryPolicy, step: Int, onText: ((String) -> Unit)?, hasNext: Boolean,
    ): Pair<ModelReply, ChatModel> {
        lastRetryWaitMs = 0
        val members = if (pool is SingleMemberPool) pool.members else pool.ordered(needOf(systemPrompt, history, specs))
        val since = Since()
        val tries = if (members.size > 1) minOf(policy.maxRetries, 1) else policy.maxRetries
        for ((i, member) in members.withIndex()) {
            val more = i < members.lastIndex
            val began = now()
            try {
                val reply = fromModel(history, specs, member.model, ModelRetry(policy, tries, more || hasNext), step, onText, since)
                pool.noteResult(member, now() - began, null)
                return reply to member.model
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pool.noteResult(member, now() - began, e)
                if (!more || (e is ModelError && !FailoverPolicy.canFailover(e))) throw e
                onText?.invoke("")
                emit(RunEvent.State(now(), "model_route", "${pool.groupName ?: "group"} ${member.label} -> ${members[i + 1].label} ${RetryPolicy.label(e)}"))
            }
        }
        throw ModelError.GroupUnavailable(pool.groupName.orEmpty(), "no members available")
    }

    private suspend fun fromModel(
        history: List<Message>, specs: List<ToolSpec>, using: ChatModel, retrier: ModelRetry, step: Int, onText: ((String) -> Unit)?, since: Since,
    ): ModelReply {
        val request = fit.Request(using, readableBy(using, history), needOf(systemPrompt, emptyList(), specs).estimatedTokens)
        while (true) {
            val messages = request.messages()
            if (tools.inlineScreen) tools.setVisibleObservations(visibleReads(messages))
            try {
                if (ModelRetry.restsFor(using.name) > WORTH_TELLING_MS) busy(true)
                try {
                    ModelRetry.beforeSend(using.name)
                } finally {
                    busy(false)
                }
                val sentAt = now()
                lastRetryWaitMs = sentAt - (since.ms ?: sentAt.also { since.ms = it })
                val send: suspend () -> ModelReply = { send(using, messages, specs, step, onText) }
                val reply = trace?.modelCall(step, using, tools::verb, request.change, messages, send) ?: send()
                ModelRetry.succeeded(using.name)
                request.answered(reply.usage)
                return reply
            } catch (e: ModelError) {
                onText?.invoke("")
                if (e is ModelError.ContextTooLong) { if (request.tooLong()) continue else throw e }
                val wait = retrier.waitAfter(e, using.name, waitedInTask) ?: throw e
                waitedInTask += wait
                emit(RunEvent.State(now(), "model_retry", "${roleOf(using)} ${RetryPolicy.label(e)} #${retrier.retries} ${wait}ms"))
                retrier.pause(e, wait)
            }
        }
    }

    private suspend fun send(using: ChatModel, messages: List<Message>, specs: List<ToolSpec>, step: Int, onText: ((String) -> Unit)?): ModelReply {
        val metered = currentCoroutineContext()[ConversationMeter] != null && roleOf(using) == ROLE_MAIN
        return withContext(if (metered) OneToolCall + ConversationMeter.MainRequest(step) else OneToolCall) {
            using.ask(promptTransform?.invoke(systemPrompt) ?: systemPrompt, messages, specs, onText)
        }
    }

    /** Thoughts and marks of other models are left out: a server refuses those of another. */
    private fun readableBy(using: ChatModel, history: List<Message>): List<Message> {
        if (authors.isEmpty() && using === model) return history
        fun own(author: ChatModel) = using === author || (using as? ModelPool)?.owns(author) == true
        return history.map { m -> if (m.role != Role.Assistant || own(authors[m] ?: model)) m else stripForeignPrivate(listOf(m)).first() }
    }

    companion object {
        private const val WORTH_TELLING_MS = 1_500L
        const val ROLE_MAIN = "main"
        const val ROLE_LIGHT = "light"

        /** A small model was asked, but its answer was not used. */
        const val ROLE_LIGHT_REJECTED = "light_rejected"
    }
}

/** The screens that a model sees in full in [messages]. Only to these may a later one be told as changes. */
internal fun visibleReads(messages: List<Message>): Set<String> =
    messages.asSequence().flatMap { it.parts }.filterIsInstance<Part.ToolResult>().mapNotNull { jsonObjectIn(it.content) }
        .mapNotNull { o -> o["screen"] as? JsonObject ?: o.takeIf(ScreenElementTable::hasRows) }
        .mapNotNull { (it["snapshotId"] as? JsonPrimitive)?.contentOrNull }.toSet()
