package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.run.Delivery
import com.shlok.ezer.core.engine.run.Interaction
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.RunEventBus
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.run.RunProvenance
import com.shlok.ezer.core.engine.run.RunSpec
import com.shlok.ezer.core.engine.run.record.RunEvent
import com.shlok.ezer.core.engine.run.record.RunSink
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.GuardVerdict
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.Outcome
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Clean-room pure-JVM agent loop for `core/engine/agent`.
 * Executes model turns, tool calls, guards, steering, redirects, answer review,
 * and closeout with strict adherence to `loop.md` and Q12-Q28.
 */
class AgentLoop(
    private val model: ChatModel,
    private val basePrompt: String,
    private val offeredTools: List<ToolSpec> = emptyList(),
    private val executeTool: suspend (step: Int, call: Part.ToolCall) -> ToolExecution,
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
    private val sink: RunSink = RunSink.NONE,
    private val confirmations: ConfirmationGate? = null,
    private val verifier: Verifier? = null,
    private val manualControl: ManualControl? = null,
    private val router: ModelRouter? = null,
    private val modelFallbacks: List<ChatModel> = emptyList(),
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val flags: SpeedFlags = SpeedFlags(),
    private val interaction: Interaction? = null,
    private val beforeAccept: (suspend (String) -> BeforeAccept)? = null,
    private val reviewFinalAnswer: Boolean = true,
    private val inputTimeoutMs: Long = DEFAULT_INPUT_TIMEOUT_MS,
    private val confirmTimeoutMs: Long? = null,
    private val isCompositeTool: (String) -> Boolean = { false },
    private val verbOf: (String) -> Verb? = { name -> toolNameToVerb(name) },
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val promptTransform: (String) -> String = { it },
    private val stages: TaskStages? = null,
) {
    val events = RunEventBus().also { it.subscribe(sink) }

    private val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()

    val caller = ModelCaller(
        main = model,
        fallbacks = modelFallbacks,
        router = router,
        retryPolicy = retryPolicy,
        clock = clock,
        sleep = sleep,
    )

    private val user = UserExchange(
        setState = { _state.value = it },
        emit = { events.event(it) },
        clock = clock,
        inputTimeoutMs = inputTimeoutMs,
        confirmTimeoutMs = confirmTimeoutMs,
    )

    val activeAsk: Delivery.Ask? get() = user.activeAsk

    @Volatile var taskText: String? = null
        private set
    @Volatile var handsOn: Boolean = false
        private set
    @Volatile private var cancelRequested: Boolean = false
    @Volatile private var runJob: Job? = null

    fun cancel() {
        cancelRequested = true
        runJob?.cancel()
    }

    fun startNothingMore() {
        cancelRequested = true
    }

    fun answerInput(text: String): Boolean = user.answerInput(text)
    fun cancelInput(askId: String): Boolean = user.cancelInput(askId)
    fun answerConfirmation(approved: Boolean): Boolean = user.answerConfirmation(approved)
    fun answerConfirmation(choice: ConfirmChoice): Boolean = user.answerConfirmation(choice)
    fun resumeAfterTakeover(result: HandBack): Boolean = user.resumeAfterTakeover(result)
    fun resumeAfterTakeover(note: String): Boolean = user.resumeAfterTakeover(note)

    suspend fun run(task: String, priorTurns: List<String> = emptyList()): TaskState {
        val spec = RunSpec(
            id = com.shlok.ezer.core.engine.run.RunId("run-${clock()}"),
            goal = task,
            threadId = "default",
        )
        return runInternal(spec, priorTurns, inbox = null)
    }

    suspend fun run(spec: RunSpec, inbox: RunInbox): TaskState {
        val formattedPrior = spec.priorTurns.mapNotNull { turn ->
            val lines = buildList {
                if (turn.userText.isNotBlank()) add("User: ${turn.userText}")
                val reply = turn.result?.takeIf { it.isNotBlank() } ?: turn.outcome.takeIf { it.isNotBlank() }
                if (reply != null) add("Assistant: $reply")
                turn.note?.takeIf { it.isNotBlank() }?.let { add("Note: $it") }
            }
            lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
        return runInternal(spec, formattedPrior, inbox)
    }

    private suspend fun runInternal(spec: RunSpec, priorTurns: List<String>, inbox: RunInbox?): TaskState {
        cancelRequested = false
        handsOn = false
        taskText = spec.goal
        caller.reset()
        confirmations?.reset()
        user.begin(spec.threadId, spec.provenance, interaction)

        inbox?.bind(object : RunInbox.Handler {
            override suspend fun answer(text: String, askId: String?): Boolean = user.answerInput(text, askId)
            override suspend fun confirm(choice: ConfirmChoice, askId: String?): Boolean = user.answerConfirmation(choice, askId)
            override suspend fun handBack(result: HandBack, askId: String?): Boolean = user.resumeAfterTakeover(result, askId)
            override fun cancel() = this@AgentLoop.cancel()
        })

        events.event(
            RunEvent.TaskStarted(
                atMs = clock(),
                goal = spec.goal,
                model = model.name,
                origin = spec.provenance.origin.name,
                stepLimit = if (maxSteps == UNLIMITED_STEPS) null else maxSteps,
            ),
        )

        var end: TaskState? = null
        try {
            val ctx = inbox?.signal ?: EmptyCoroutineContext
            end = withContext(ctx) {
                val deferred = async { executeLoop(spec.goal, priorTurns, spec.provenance, inbox) }
                runJob = deferred
                if (cancelRequested) {
                    deferred.cancel()
                }
                deferred.await()
            }
        } catch (e: CancellationException) {
            if (cancelRequested || inbox?.wasCancelled == true) {
                end = TaskState.Cancelled
            } else {
                throw e
            }
        } finally {
            runJob = null
            user.clear()
            confirmations?.reset()
            val finalEnd = end ?: TaskState.Failed(FailureTexts.fallback(FailureCode.Aborted), FailKind.Model, FailureCode.Aborted)
            _state.value = finalEnd
            val wireOutcome = when (finalEnd) {
                is TaskState.Succeeded -> finalEnd.wireOutcome
                is TaskState.Failed -> "failed"
                TaskState.Cancelled -> "cancelled"
                else -> "error"
            }
            val detail = when (finalEnd) {
                is TaskState.Succeeded -> finalEnd.answer
                is TaskState.Failed -> finalEnd.reason
                TaskState.Cancelled -> "Cancelled"
                else -> FailureTexts.fallback(FailureCode.Aborted)
            }
            val kind = (finalEnd as? TaskState.Failed)?.kind?.name?.lowercase()
            events.event(RunEvent.TaskEnded(clock(), wireOutcome, detail, kind))
            inbox?.close()
        }
        return end ?: TaskState.Failed(FailureTexts.fallback(FailureCode.Aborted), FailKind.Model, FailureCode.Aborted)
    }

    private suspend fun executeLoop(
        goal: String,
        priorTurns: List<String>,
        provenance: RunProvenance,
        inbox: RunInbox?,
    ): TaskState.Terminal {
        val system = promptTransform(basePrompt)
        val guards = OperationGuards(if (maxSteps == UNLIMITED_STEPS) null else maxSteps)
        val evidence = EvidenceLedger()
        val eachLoop = EachLoopDetector()
        val newData = NewDataTracker()
        val contextBuilder = ContextBuilder(ContextBudget.forWindow(model.capabilities.contextTokens))
        val compressor = ContextCompressor(ContextLimits.of(model.capabilities.contextTokens, model.capabilities.compactionTriggerTokens, model.capabilities.maxOutputTokens))
        val history = AgentLoopPrep.prepareOpening(
            goal = goal,
            priorTurns = priorTurns,
            provenance = provenance,
            contextBuilder = contextBuilder,
            emit = { events.event(it) },
            clock = clock,
        ).toMutableList()
        val pinned = contextBuilder.pinnedMessages()

        var latestWords: String? = goal
        var acted = false
        var outward = false
        var unreadChange = false
        var changeWentThrough = false
        var endQuestioned = false
        var emptyNudged = false
        var leakNudged = false
        var followUpNudged = false
        var resultReadNudged = false
        var languageNudged = false
        var gapsNudged = false
        var truncatedTurns = 0
        var carriedBody: String? = null
        var lastOk = true
        var lastChanged: Boolean? = null

        val startedMs = clock()
        var openingRecorded = false

        val stepLimit = if (maxSteps == UNLIMITED_STEPS) Int.MAX_VALUE else maxSteps
        var step = 1
        while (step <= stepLimit) {
            if (cancelRequested) return TaskState.Cancelled

            // 1. Append queued steers
            if (inbox != null && inbox.hasSteers()) {
                val steers = inbox.takeSteers()
                AgentLoopPrep.appendSteers(history, steers, { events.event(it) }, clock)?.let { latestWords = it }
            }

            // 2. Progress check notice (50% / 75%)
            if (stepLimit != Int.MAX_VALUE) {
                TurnPolicy.beforeStep(TurnSnapshot(step, stepLimit))?.let { AgentLoopPrep.appendNotice(history, it) }
            }

            // 3. Runtime state
            AgentLoopPrep.appendRuntimeState(history, step, stepLimit, latestWords)

            // 4. Update state
            _state.value = TaskState.Running(step)

            // 5. Opening mark once
            if (!openingRecorded) {
                openingRecorded = true
                events.event(RunEvent.State(clock(), OPENING_STATE, (clock() - startedMs).toString()))
            }

            // 6. Manual control gate
            manualControl?.awaitAutomatic()
            val controlVersion = manualControl?.version ?: 0L

            // 7. Compress context if needed
            val compressed = compressor.compress(
                history = history,
                overhead = TokenEstimate.of(system),
                calibrationScale = caller.calibrationScale,
            )
            val sendMessages = if (compressed.rewritten) {
                if (compressed.foldedSteps > 0) events.event(RunEvent.Compressed(clock(), compressed.foldedSteps))
                ContextRecovery.ensure(compressed.messages, pinned)
            } else {
                history
            }

            // 8. Call model racing against redirect
            val partial = StringBuilder()
            val stepCtx = StepContext(
                step = step,
                lastOk = lastOk,
                lastHadGuard = guards.stop != null,
                lastChanged = lastChanged,
                lastWasRecovery = false,
                sameAppAsLast = true,
                hasImages = sendMessages.any { m -> m.parts.any { it is Part.Image } },
            )
            val race = try {
                AgentLoopFinish.routedOrRedirect(inbox, onStreamChunk = { partial.append(it) }) { onText ->
                    caller.routed(
                        system = system,
                        messages = sendMessages,
                        tools = offeredTools,
                        ctx = stepCtx,
                        needsMainForCall = { call ->
                            router?.needsMain(call, verbOf) == true
                        },
                        onText = onText,
                        onOverflow = { msgs ->
                            val compressedOverflow = compressor.overflow(msgs, TokenEstimate.of(system))
                            ContextRecovery.ensure(compressedOverflow.messages, pinned)
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return StopRules.modelFailed(e)
            }

            if (race is AgentLoopFinish.ModelRaceResult.Redirected) {
                val steers = inbox?.takeSteers().orEmpty()
                AgentLoopFinish.keepInterrupted(history, partial.toString(), steers, { events.event(it) }, clock)
                AgentLoopPrep.appendSteers(history, steers, { events.event(it) }, clock)?.let { latestWords = it }
                continue
            }

            val callRes = (race as AgentLoopFinish.ModelRaceResult.Replied).result
            val reply = callRes.reply

            // 9. Re-check manual control after model call
            manualControl?.awaitAutomatic()
            if ((manualControl?.version ?: 0L) != controlVersion) {
                AgentLoopPrep.appendNotice(history, "Manual control changed during the previous step. The proposed action was discarded.")
                step++
                continue
            }

            // 10. Commit assistant message
            val assistantMsg = Message(Role.Assistant, reply.parts, Author.Ezer)
            history += assistantMsg
            caller.noteReply(assistantMsg, TokenEstimate.of(sendMessages), reply.usage)

            val toolCalls = reply.parts.filterIsInstance<Part.ToolCall>()
            val first = toolCalls.firstOrNull()
            val text = reply.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }.trim()

            // Parallel extra tool calls get synthetic error
            for (extra in toolCalls.drop(1)) {
                history += Message(
                    Role.Tool,
                    listOf(Part.ToolResult(extra.id, "{\"ok\":false,\"error\":\"parallel_tool_call_skipped\"}", isError = true)),
                    Author.Ezer,
                )
            }

            events.event(
                RunEvent.ModelReply(
                    atMs = clock(),
                    step = step,
                    text = text,
                    tool = first?.name,
                    argsJson = first?.argsJson,
                    inputTokens = reply.usage?.inputTokens,
                    outputTokens = reply.usage?.outputTokens,
                    cachedTokens = reply.usage?.cachedInputTokens,
                    latencyMs = callRes.latencyMs,
                    model = callRes.model.name,
                    role = callRes.role.name.lowercase(),
                    retryWaitMs = callRes.retryWaitMs,
                ),
            )

            // 11. Truncated tool call guard
            if (first != null && reply.stopReason == StopReason.MaxTokens) {
                truncatedTurns++
                events.event(RunEvent.State(clock(), "truncated_tool_call", first.name))
                history += Message(
                    Role.Tool,
                    listOf(Part.ToolResult(first.id, "{\"ok\":false,\"error\":\"truncated_tool_call\"}", isError = true)),
                    Author.Ezer,
                )
                if (truncatedTurns >= 3) return StopRules.noAnswer()
                step++
                continue
            }
            truncatedTurns = 0

            // 12. Answer path
            if (first == null) {
                if (inbox != null && inbox.hasSteers()) {
                    val steers = inbox.takeSteers()
                    AgentLoopFinish.keepFinished(steers, { events.event(it) }, clock)
                    AgentLoopPrep.appendSteers(history, steers, { events.event(it) }, clock)?.let { latestWords = it }
                    continue
                }
                if (text.isEmpty() || reply.stopReason == StopReason.MaxTokens) {
                    if (emptyNudged) return StopRules.noAnswer()
                    emptyNudged = true
                    AgentLoopPrep.appendNotice(history, TurnPolicy.afterEmpty(reply.stopReason == StopReason.MaxTokens))
                    step++
                    continue
                }
                val leak = LeakedToolCall.detect(text, offeredTools.map { it.name })
                if (leak != null) {
                    if (leakNudged) return StopRules.toolCallAsText()
                    leakNudged = true
                    events.event(RunEvent.State(clock(), "tool_call_as_text", leak.toolName ?: leak.marker))
                    AgentLoopPrep.appendNotice(history, TurnPolicy.leakedToolCall(leak.toolName))
                    step++
                    continue
                }
                if (confirmations?.hasGrant == true && !followUpNudged) {
                    followUpNudged = true
                    AgentLoopPrep.appendNotice(history, TurnPolicy.followUp())
                    step++
                    continue
                }
                if (beforeAccept != null) {
                    when (val decision = beforeAccept.invoke(text)) {
                        is BeforeAccept.Continue -> {
                            AgentLoopPrep.appendNotice(history, decision.note)
                            step++
                            continue
                        }
                        BeforeAccept.Accept -> Unit
                    }
                }
                if (!reviewFinalAnswer && unreadChange && !resultReadNudged) {
                    resultReadNudged = true
                    AgentLoopPrep.appendNotice(history, TurnPolicy.unreadChange())
                    step++
                    continue
                }
                val langMismatch = ReplyLanguage.mismatch(goal, text)
                if (langMismatch != null && !languageNudged) {
                    languageNudged = true
                    AgentLoopPrep.appendNotice(history, TurnPolicy.language(langMismatch.expected, langMismatch.actual))
                    step++
                    continue
                }

                val merged = AnswerCarry.merge(text, carriedBody)
                val review = if (reviewFinalAnswer) {
                    _state.value = TaskState.Running(step, VERIFYING_NOTE)
                    AnswerReview.review(step, goal, merged, ReviewFacts(acted, outward, unreadChange), evidence, verifier, { events.event(it) }, clock)
                } else {
                    ReviewResult(reviewed = false, verified = true)
                }
                if (review.unconfirmed.isNotEmpty() && !gapsNudged) {
                    gapsNudged = true
                    events.event(RunEvent.Unconfirmed(clock(), step, review.unconfirmed))
                    AgentLoopPrep.appendNotice(history, TurnPolicy.unconfirmed(review.unconfirmed))
                    step++
                    continue
                }
                if (review.unconfirmed.isNotEmpty()) {
                    events.event(RunEvent.Unconfirmed(clock(), step, review.unconfirmed))
                }
                if (cancelRequested || inbox?.wasCancelled == true) return TaskState.Cancelled
                if (inbox != null && !inbox.closeUnlessSteered()) {
                    val steers = inbox.takeSteers()
                    AgentLoopPrep.appendSteers(history, steers, { events.event(it) }, clock)?.let { latestWords = it }
                    continue
                }
                if (cancelRequested || inbox?.wasCancelled == true) return TaskState.Cancelled
                return TaskState.Succeeded(
                    answer = merged,
                    verified = review.verified,
                    note = review.note,
                    unconfirmed = review.unconfirmed,
                    reviewed = review.reviewed,
                )
            }

            // 13. Tool path
            emptyNudged = false
            leakNudged = false
            AnswerCarry.extractBody(text)?.let { carriedBody = it }
            acted = true
            val verb = verbOf(first.name)
            if (verb == null || verb !in DISCUSSION_LOOKUP_VERBS) {
                handsOn = true
            }
            if (verb != Verb.AskUser && verb != Verb.RequestConfirmation && verb != Verb.HandToUser) {
                stages?.planIfNeeded(goal)
            }

            // Composite tool / do_steps refusal while a single-use grant is active
            if (confirmations?.hasGrant == true && ((flags.batchSteps && first.name == BatchRunner.DO_STEPS_TOOL) || isCompositeTool(first.name))) {
                val refusal = buildJsonObject {
                    put("ok", false)
                    put("error", "approved_step_first")
                    put("message", APPROVED_STEP_FIRST)
                }.toString()
                history += Message(Role.Tool, listOf(Part.ToolResult(first.id, refusal, isError = true)), Author.Ezer)
                events.event(
                    RunEvent.ToolResult(
                        atMs = clock(),
                        step = step,
                        tool = first.name,
                        resultJson = refusal,
                        changed = false,
                        screenshotId = null,
                        callId = first.id,
                    ),
                )
                step++
                continue
            }

            val exec = if (flags.batchSteps && first.name == BatchRunner.DO_STEPS_TOOL) {
                val (payload, batchStop) = AgentLoopBatch.run(
                    step = step,
                    callId = first.id,
                    argsJson = first.argsJson,
                    flags = flags,
                    eachLoop = eachLoop,
                    steerWaiting = { inbox?.hasSteers() == true },
                    guardStop = { guards.stop },
                    executeStep = { idx, bs ->
                        val subCall = Part.ToolCall("${first.id}_sub_$idx", bs.tool, bs.argsJson)
                        val subExec = executeTool(step, subCall)
                        val ok = subExec.content["ok"]?.jsonPrimitive?.booleanOrNull != false
                        val needsConfirm = subExec.outcome is Outcome.Confirm
                        BatchStepResult(idx, bs.tool, ok, subExec.content.toString(), requiresConfirmation = needsConfirm)
                    },
                    emit = { events.event(it) },
                    clock = clock,
                )
                history += Message(Role.Tool, listOf(Part.ToolResult(first.id, payload, isError = batchStop != null)), Author.Ezer)
                if (batchStop != null) return batchStop
                step++
                continue
            } else {
                executeTool(step, first)
            }

            val ok = exec.content["ok"]?.jsonPrimitive?.booleanOrNull != false
            lastOk = ok
            lastChanged = exec.changed
            if (exec.changed == true) {
                unreadChange = true
                if (ok) changeWentThrough = true
            }
            val resultText = if (flags.tablesAtBirth && ok) {
                ScreenElementTable.text(exec.content.toString())
            } else {
                exec.content.toString()
            }
            if (ok && verb != null && verb !in DISCUSSION_LOOKUP_VERBS && verb != Verb.Observe && verb != Verb.ListElements && verb != Verb.ReadPage) {
                outward = true
            }
            if (verb == Verb.Observe || verb == Verb.ListElements || verb == Verb.ReadPage) {
                unreadChange = false
                guards.frame(id = "$step:${first.name}", hash = resultText.hashCode().toLong())
            } else {
                guards.noteAction()
                val effectKind = if (exec.changed == false) "no_effect" else "changed"
                guards.effect(effectKind)
            }
            history += Message(Role.Tool, listOf(Part.ToolResult(first.id, resultText, isError = !ok)), Author.Ezer)
            events.event(
                RunEvent.ToolResult(
                    atMs = clock(),
                    step = step,
                    tool = first.name,
                    resultJson = resultText,
                    changed = exec.changed,
                    screenshotId = null,
                    callId = first.id,
                ),
            )

            // Track new data & each-loop
            newData.after(verb, "obs", exec.place?.kind?.name.orEmpty(), exec.place?.name.orEmpty(), resultText)
            if (eachLoop.feed(verb, ok)) {
                AgentLoopPrep.appendNotice(history, "You repeated the same sequence of steps 3 times. Consider using do_each if supported.")
            }

            // StopRules check
            val stop = StopRules.afterAction(exec.outcome, guards.stop)
            if (stop != null) {
                if (exec.outcome is Outcome.Failure && changeWentThrough && !endQuestioned) {
                    endQuestioned = true
                    AgentLoopPrep.appendNotice(history, TurnPolicy.endNotDoneAfterChange())
                    step++
                    continue
                }
                if (inbox != null && !inbox.closeUnlessSteered()) {
                    val steers = inbox.takeSteers()
                    AgentLoopPrep.appendSteers(history, steers, { events.event(it) }, clock)?.let { latestWords = it }
                    continue
                }
                return stop
            }

            if (newData.exhausted) {
                if (cancelRequested || inbox?.wasCancelled == true) return TaskState.Cancelled
                return AgentLoopFinish.finalTurn(Closeout.NoNewData, step + 1, maxSteps, history, system, offeredTools, caller, inbox, { events.event(it) }, clock)
            }

            step++
        }

        // After maxSteps
        if (cancelRequested || inbox?.wasCancelled == true) return TaskState.Cancelled
        if (inbox != null && inbox.hasSteers()) {
            AgentLoopPrep.appendSteers(history, inbox.takeSteers(), { events.event(it) }, clock)
        }
        return AgentLoopFinish.finalTurn(Closeout.StepLimit, step, maxSteps, history, system, offeredTools, caller, inbox, { events.event(it) }, clock)
    }

    companion object {
        const val STEER_MARKER = "<user_interjection>"
        const val END_QUESTION_SOURCE = "end_not_done"
        const val DEFAULT_MAX_STEPS = 60
        const val UNLIMITED_STEPS = Int.MAX_VALUE
        const val DEFAULT_INPUT_TIMEOUT_MS = 15 * 60_000L
        const val OPENING_STATE = "opening_ms"
        const val APP_CANDIDATES_STATE = "app_candidates"
        const val VERIFYING_NOTE = "Verifying the result"
        const val UNCONFIRMED_NOTE = "Not confirmed: "
        const val APPROVED_STEP_FIRST =
            "Do the approved step on its own first: the user approved one action. Do exactly that action as a single tool call (not inside do_steps or web_script), then continue."
        const val HANDBACK_NOTE = UserExchange.HANDBACK_NOTE
        const val USER_FINISHED_NOTE = UserExchange.USER_FINISHED_NOTE

        val DISCUSSION_LOOKUP_VERBS: Set<Verb> = setOf(
            Verb.MemorySearch,
            Verb.KnowledgeSearch,
            Verb.KnowledgeRead,
            Verb.SkillSearch,
            Verb.SkillRead,
            Verb.HistoryRead,
            Verb.NoticesRead,
        )

        private fun toolNameToVerb(name: String): Verb? {
            val pascal = name.split('_').joinToString("") { part ->
                part.replaceFirstChar { it.uppercaseChar() }
            }
            return Verb.entries.firstOrNull { it.name.equals(pascal, ignoreCase = true) }
        }
    }
}
