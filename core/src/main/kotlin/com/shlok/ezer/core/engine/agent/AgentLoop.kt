package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.agent.BeforeAccept
import com.shlok.ezer.core.agent.FailureCode
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.action.ApprovalPolicy
import com.shlok.ezer.core.engine.action.OutwardPacing
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.agent.end.FailureTexts
import com.shlok.ezer.core.engine.agent.loop.AnswerReview
import com.shlok.ezer.core.engine.agent.loop.RecordOrder
import com.shlok.ezer.core.engine.agent.loop.RouteReplay
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.agent.loop.UserExchange
import com.shlok.ezer.core.engine.agent.model.ModelCaller
import com.shlok.ezer.core.engine.agent.model.ModelRouter
import com.shlok.ezer.core.engine.agent.model.RetryPolicy
import com.shlok.ezer.core.engine.agent.model.ask
import com.shlok.ezer.core.engine.agent.progress.TaskStages
import com.shlok.ezer.core.engine.general.answer
import com.shlok.ezer.core.engine.knowledge.AppKindLookup
import com.shlok.ezer.core.engine.knowledge.ChannelFacts
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.ProfileEntry
import com.shlok.ezer.core.engine.run.RunEventBus
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.run.trace.RunTrace
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.engine.screen.map.ScreenMapStore
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.replay.RouteMatcher
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.Interaction
import com.shlok.ezer.core.run.LocalInteraction
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.tool.AskPort
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.HandBackOutcome
import java.time.ZoneId
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Works on one task until it is done: asks the model what to do next, does it, tells it what came of it, and so on, for at most [maxSteps].
 * One for each task. This is what the rest of the app sees of it; what happens in between is in [TaskTalk], [TaskSteps] and [TaskEnd].
 */
class AgentLoop(
    internal val model: ChatModel,
    internal val tools: ToolDispatcher,
    internal val basePrompt: String,
    internal val maxSteps: Int = DEFAULT_MAX_STEPS,
    /** Waits here before each action, for example while the user has paused the task. */
    internal val gate: suspend (setWaiting: (TaskState?) -> Unit) -> Unit = {},
    internal val knowledge: KnowledgeStore? = null,
    internal val screenMaps: ScreenMapStore? = null,
    sink: RunSink = RunSink.NONE,
    /** Package and name of each. */
    internal val installedApps: suspend () -> List<Pair<String, String>> = { emptyList() },
    internal val appKinds: AppKindLookup? = null,
    verifier: Verifier? = null,
    /** Null: nothing is asked, and what would have to be is not offered. */
    internal val confirmations: ConfirmationGate? = ConfirmationGate(),
    internal val approvals: ApprovalSettings = ApprovalSettings.BALANCED,
    confirmTimeoutMs: Long? = null,
    internal val selfPackage: String? = null,
    inputTimeoutMs: Long = DEFAULT_INPUT_TIMEOUT_MS,
    internal val channelFacts: (suspend () -> ChannelFacts)? = null,
    val flags: SpeedFlags = SpeedFlags.OFF,
    internal val clock: () -> Long = System::currentTimeMillis,
    router: ModelRouter? = null,
    /** Plans the stages of a task that needs several apps. Without one the main model does. */
    internal val stagePlanner: ChatModel? = null,
    routes: RouteMatcher? = null,
    internal val skills: GuideCatalog? = null,
    internal val recommendSkills: Boolean = true,
    internal val memory: MemoryStore? = null,
    internal val zone: ZoneId = ZoneId.systemDefault(),
    retry: RetryPolicy = RetryPolicy(),
    /** Has a last word before an answer is taken. */
    internal val beforeAccept: suspend (answer: String) -> BeforeAccept = { BeforeAccept.Accept },
    internal val interaction: Interaction = LocalInteraction,
    internal val profileSnapshot: List<ProfileEntry> = emptyList(),
    /** What was gathered from the user's notifications. */
    internal val observed: String? = null,
    internal val deskNote: String? = null,
    /** What the user said to the front desk. It counts as said for this task too. */
    internal val deskWords: List<String> = emptyList(),
    internal val miniapps: String? = null,
    internal val streamReplies: Boolean = false,
    internal val userScreens: UserScreenSource? = null,
    internal val reviewFinalAnswer: Boolean = true,
    internal val outwardPacing: OutwardPacing = OutwardPacing.Off,
    modelFallbacks: List<ChatModel> = emptyList(),
    internal val trace: RunTrace? = null,
    promptTransform: (suspend (String) -> String)? = null,
    internal val personaLabel: String? = null,
    copyName: (String) -> String? = { null },
    internal val stages: TaskStages? = null,
) {
    init { require(maxSteps > 0) { "maxSteps must be positive" } }

    val events = RunEventBus()
    internal val sink = RecordOrder(events)
    private val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()

    private val _waitsForModel = MutableStateFlow(false)

    /** The limit of the model is reached, and the task waits until it may ask again. */
    val waitsForModel: StateFlow<Boolean> = _waitsForModel.asStateFlow()
    internal val caller = ModelCaller(model, tools, router, flags, retry, ::emit, ::now, trace, modelFallbacks, { _waitsForModel.value = it }).also { it.promptTransform = promptTransform }
    internal val review = AnswerReview(tools, verifier, ::emit, ::now)
    internal val user = UserExchange(tools, confirmations, confirmTimeoutMs, inputTimeoutMs, { tools.utterances }, ::show, ::emit, ::now, copyName)
    internal val replay = routes?.let { RouteReplay(it, tools, ::awaitGate, ::working, ::emit, clock) }

    init {
        events.subscribe(sink)
        trace?.let { events.subscribe(it) }
        tools.captureTargets = flags.replay
        tools.observer = { record { this.sink.observed(RunEvent.Observed.of(it)) } }
        tools.observeMcpCalls(::showMcpCall)
        tools.ctx.ask = object : AskPort {
            override val asksFirst get() = approvals.asksFirst
            override suspend fun awaitAnswer(prompt: String, options: List<String>?) = user.awaitAnswer(prompt, options).also { show(step) }
        }
    }

    internal var provenance = RunProvenance()
        private set

    /** What the task is doing, also while it waits for something else. */
    @Volatile private var step: TaskState = TaskState.Idle
    @Volatile private var job: Job? = null
    @Volatile internal var cancelRequested = false
    @Volatile private var ended: TaskState? = null
    @Volatile internal var usedMemory: List<String> = emptyList()

    /** The task as the model got it. */
    @Volatile var taskText: String? = null
        internal set

    /** It did more than look something up. */
    @Volatile var handsOn: Boolean = false
        internal set

    val usedMemoryIds: List<String> get() = usedMemory
    val carriedObserved: Boolean get() = observed != null
    val usedGroups: Set<String> get() = tools.used
    val activeAsk: Delivery.Ask? get() = user.activeAsk

    suspend fun run(spec: RunSpec, inbox: RunInbox): TaskState = run(spec.goal, spec.priorTurns, inbox, spec.provenance, spec.threadId, spec.replay)
    suspend fun run(task: String, priorTurns: List<Turn> = emptyList()): TaskState = run(task, priorTurns, null, RunProvenance(), "local", mayReplay = true)

    private suspend fun run(task: String, priorTurns: List<Turn>, inbox: RunInbox?, from: RunProvenance, threadId: String, mayReplay: Boolean): TaskState {
        cancelRequested = false
        provenance = from
        ended = null
        handsOn = false
        user.begin(threadId, from, interaction)
        inbox?.bind(object : RunInbox.Handler {
            override suspend fun answer(text: String, askId: String?) = user.answerInput(text, askId)
            override suspend fun confirm(choice: ConfirmChoice, askId: String?) = user.answerConfirmation(choice, askId)
            override suspend fun handBack(result: HandBack, askId: String?) = user.resumeAfterTakeover(result, askId)
            override fun cancel() = this@AgentLoop.cancel()
        })
        caller.reset(basePrompt)
        replay?.reset()
        confirmations?.reset()
        tools.utterances?.clear()
        emit(RunEvent.TaskStarted(
            now(), Redactor.text(task), model.name, origin = from.origin.takeIf { it != RunOrigin.Ui }?.name?.lowercase(), stepLimit = maxSteps.takeIf { it != UNLIMITED_STEPS },
        ))
        personaLabel?.let { emit(RunEvent.State(now(), "persona", it)) }
        if (previewOnly) emit(RunEvent.State(now(), RunEvent.State.PREVIEW, ""))
        var end: TaskState? = null
        try {
            return untilStopped(task, priorTurns, inbox, mayReplay).also { end = it; ended = it }
        } catch (e: CancellationException) {
            end = TaskState.Cancelled
            throw e
        } finally {
            tools.taskEnded()
            emit(endOf(end))
            inbox?.close()
        }
    }

    /** When [cancel] stops it, that is how the task ended. When the surroundings go away, that is passed on. */
    private suspend fun untilStopped(task: String, priorTurns: List<Turn>, inbox: RunInbox?, mayReplay: Boolean): TaskState {
        val end = try {
            coroutineScope {
                val body = async(inbox?.signal ?: EmptyCoroutineContext) { TaskSteps.start(this@AgentLoop, task, priorTurns, inbox, mayReplay).run() }
                job = body
                if (cancelRequested) body.cancel()
                body.await()
            }
        } catch (e: CancellationException) {
            if (!cancelRequested) throw e
            TaskState.Cancelled
        } finally {
            job = null
            user.clear()
            confirmations?.reset()
        }
        show(end)
        return end
    }

    fun cancel() {
        cancelRequested = true
        job?.cancel()
    }

    /** For the way that was gone: whether the task was a success is only known later. */
    suspend fun noteOutcome(outcome: RunOutcome) { ended?.let { replay?.noteResult(it, outcome) } }

    suspend fun resumeAfterTakeover(result: HandBack) = user.resumeAfterTakeover(result)
    suspend fun resumeAfterTakeover(note: String) = resumeAfterTakeover(HandBack(HandBackOutcome.complete, userFinished = note == USER_FINISHED_NOTE))
    suspend fun answerInput(text: String): Boolean = user.answerInput(text)
    fun cancelInput(askId: String): Boolean = user.cancelInput(askId)
    suspend fun answerConfirmation(choice: ConfirmChoice) = user.answerConfirmation(choice)
    suspend fun answerConfirmation(approved: Boolean) = answerConfirmation(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny)

    internal fun show(s: TaskState) { _state.value = s }

    /** [s] is also what is shown again after waiting for something. */
    internal fun working(s: TaskState) { step = s; show(s) }
    internal fun resumesAt(s: TaskState) { step = s }

    internal suspend fun awaitGate() {
        try {
            gate { waiting ->
                show(waiting ?: step)
                if (waiting != null) emit(if (waiting is TaskState.Held) RunEvent.State(now(), waiting.reason.code, detail(waiting.reason.why)) else RunEvent.State(now(), waiting::class.simpleName.orEmpty(), ""))
            }
        } finally {
            show(step)
        }
    }

    /** Shows which connected service is being asked, until the result is there. */
    private fun showMcpCall(connector: String): () -> Unit {
        val before = _state.value as? TaskState.Running ?: return {}
        val calling = before.copy(mcpConnector = connector)
        _state.compareAndSet(before, calling)
        return { _state.compareAndSet(calling, before) }
    }

    /** The whole system prompt for the tools on offer now. */
    internal fun systemPrompt(offered: List<ToolSpec>, all: Boolean = false): String =
        SystemPrompt.assemble(basePrompt, tools.promptSections(offered, all) + SystemPrompt.modeSections(approvals.mode(), provenance))

    internal fun now() = clock()
    internal fun detail(s: String) = RunEvent.clip(Redactor.text(s))
    internal fun emit(e: RunEvent) = record { sink.event(e) }

    /** Nothing that goes wrong with the record may stop a task. */
    internal inline fun record(block: () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
    }

    private fun endOf(end: TaskState?): RunEvent.TaskEnded = when (end) {
        is TaskState.Succeeded -> RunEvent.TaskEnded(now(), if (end.doubtful) "unverified" else "succeeded", Redactor.text(end.answer))
        is TaskState.Failed -> RunEvent.TaskEnded(now(), "failed", Redactor.text(end.reason), end.kind.name.lowercase())
        TaskState.Cancelled -> RunEvent.TaskEnded(now(), "cancelled", FailureTexts.text(FailureCode.Cancelled))
        else -> RunEvent.TaskEnded(now(), "error", FailureTexts.text(FailureCode.Aborted))
    }

    companion object {
        const val DEFAULT_MAX_STEPS = 60
        const val UNLIMITED_STEPS = Int.MAX_VALUE
        const val DEFAULT_INPUT_TIMEOUT_MS = 15 * 60_000L

        /** In front of what the user says while the task runs. */
        const val STEER_MARKER = "<user_interjection>"
        const val VERIFYING_NOTE = "Verifying the result"
        const val UNCONFIRMED_NOTE = "Not confirmed: "

        // Names in the record.
        const val OPENING_STATE = "opening_ms"
        const val APP_CANDIDATES_STATE = "app_candidates"
        const val END_QUESTION_SOURCE = "end_not_done"
        internal const val EACH_LOOP_SOURCE = "each loop"
        internal const val PAYMENT = "payment"

        val APPROVED_STEP_FIRST: String get() = Feedback["approved_step_first"]
        val HANDBACK_NOTE: String get() = UserExchange.HANDBACK_NOTE
        val USER_FINISHED_NOTE: String get() = Feedback["user_finished_note"]
    }
}

/** The whole task is a preview: nothing of it stays or leaves the phone, so nothing is learned from it either. */
val AgentLoop.previewOnly: Boolean get() = approvals.previews && ApprovalPolicy.modeOf(ApprovalMode.Preview, provenance) == ApprovalMode.Preview

/** From now on nothing is tapped, typed or sent, also while the end of the task is still being tidied up. [AgentLoop.cancel] ends it. */
fun AgentLoop.startNothingMore() { cancelRequested = true }
