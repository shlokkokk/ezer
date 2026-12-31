package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.agent.BeforeAccept
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionOutcome
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.action.FollowUp
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.action.Presented
import com.shlok.ezer.core.engine.agent.batch.BatchRunner
import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.engine.agent.context.GuideRecommender
import com.shlok.ezer.core.engine.agent.context.ScreenElementTable
import com.shlok.ezer.core.engine.agent.end.StopRules
import com.shlok.ezer.core.engine.agent.loop.Closeout
import com.shlok.ezer.core.engine.agent.loop.EachLoopDetector
import com.shlok.ezer.core.engine.agent.loop.NothingDone
import com.shlok.ezer.core.engine.agent.loop.Notice
import com.shlok.ezer.core.engine.agent.loop.NoticePolicy
import com.shlok.ezer.core.engine.agent.loop.ReplyCalls
import com.shlok.ezer.core.engine.agent.loop.ReviewFacts
import com.shlok.ezer.core.engine.agent.loop.StuckAdvice
import com.shlok.ezer.core.engine.agent.loop.StuckInput
import com.shlok.ezer.core.engine.agent.loop.StuckState
import com.shlok.ezer.core.engine.agent.loop.TurnPolicy
import com.shlok.ezer.core.engine.agent.loop.TurnSnapshot
import com.shlok.ezer.core.engine.agent.model.StepTrack
import com.shlok.ezer.core.engine.agent.model.ask
import com.shlok.ezer.core.engine.agent.progress.NewDataTracker
import com.shlok.ezer.core.engine.agent.progress.TaskProgressTracker
import com.shlok.ezer.core.engine.agent.say.LeakedToolCall
import com.shlok.ezer.core.engine.agent.say.ReplyLanguage
import com.shlok.ezer.core.engine.general.answer
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.screen.session.action
import com.shlok.ezer.core.engine.web.flag
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.tool.Outcome
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.parseArgs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Goes through a task step by step. One step is one answer of the model and the action in it. */
internal class TaskSteps private constructor(
    private val loop: AgentLoop, private val opening: TaskOpening, private val offer: ToolOffer, private val allTools: List<String>,
    private val inbox: RunInbox?, private val clock: StartClock, private val mayReplay: Boolean,
) {
    private val tools = loop.tools
    private val talk = TaskTalk(loop, inbox, offer, opening)
    private val guards = OperationGuards(loop.maxSteps)
    private val recorder = ActionRecorder(loop.sink, loop.clock, saveScreen = { id, png -> loop.sink.media(id, png) }, hide = tools.secrets::hide)
    private val executor = ActionExecutor(
        tools, guards, loop.confirmations, gate = loop::awaitGate, recorder = recorder, offScreen = tools.offScreenGuard(), approvals = loop.approvals, provenance = loop.provenance,
        selfPackage = loop.selfPackage, pacing = loop.outwardPacing, onScreenAction = loop.stages?.let { it::action }, stopped = { loop.cancelRequested },
    )
    private val progress = TaskProgressTracker(loop::now, loop::emit)
    private val end = TaskEnd(loop, talk, offer, recorder, progress, opening.earlierGoals)
    private val track = StepTrack()
    private val sameAgain = EachLoopDetector()
    private val newData = NewDataTracker()

    /** What the model said last about what it is doing. */
    private var note = ""
    private var firstToolStep: Int? = null
    private var acted = false
    private var paid = false
    private var stuck = StuckState()
    private var progressSeen = guards.progressVersion

    /** A question that was answered and nothing was done about it yet. */
    private var answered: String? = null

    /** Since the last action that failed, one went through. */
    private var changed = false

    // How often in a row the model gave nothing to go on with.
    private var reportsOnly = 0
    private var cutOffCalls = 0

    /** Things the model is told only once. */
    private enum class Once { Empty, CallAsText, NothingDone, FollowUp, ReadResult, Language, EndAfterChange }
    private val told = HashSet<Once>()

    private fun facts() = ReviewFacts(acted, outward = paid || recorder.outwardActs > 0, unreadChange = recorder.lastChangeMark?.let { !tools.readSince(it) } == true)

    suspend fun run(): TaskState {
        if (loop.flags.replay && mayReplay) loop.replay?.run(talk.task, talk.history, executor, opening.ctx, track)?.let { talk.place = it; acted = true; loop.handsOn = true }
        clock.mark("replay")
        for (step in 1..loop.maxSteps) step(step)?.let { return it }
        talk.takeSteers()
        offer.refresh()
        return end.lastTurn(loop.maxSteps + 1, facts(), Closeout.StepLimit)
    }

    /** An answer of the model, taken apart. */
    private class Reply(val calls: ReplyCalls, val text: String, val cut: Boolean, val record: (args: String?) -> Unit)

    /** Null: the task goes on. */
    private suspend fun step(step: Int): TaskState? {
        talk.takeSteers()
        TurnPolicy.beforeStep(TurnSnapshot(step, loop.maxSteps))?.let(talk::tell)
        talk.addState(step, progress.pending(step, afterFirstTool = firstToolStep == step - 1))
        loop.show(running(step))
        offer.refresh()
        var asked = loop.now()
        clock.report()?.let { loop.emit(RunEvent.State(loop.now(), AgentLoop.OPENING_STATE, it)) }

        val control = tools.manualControl
        control?.awaitAutomatic()
        val before = control?.version
        val (reply, used) = try {
            talk.ask(track, step) { asked = it } ?: return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return StopRules.modelFailed(e)
        }
        control?.awaitAutomatic()
        if (before != control?.version) {
            talk.tell("manual_control", "The screen changed. Read the current screen and reconsider the next step; the earlier proposed action was not executed.")
            return null
        }
        val r = take(step, reply, used, asked)
        val call = r.calls.action ?: return answer(step, r)
        if (!r.cut) { cutOffCalls = 0; return act(step, r, call) }
        r.record(null)
        loop.emit(RunEvent.State(loop.now(), ReplyCalls.TRUNCATED_CALL, call.name))
        talk.history += r.calls.truncated()
        return if (++cutOffCalls >= PATIENCE) StopRules.noAnswer() else null
    }

    private fun running(step: Int, tool: String? = null, reason: String? = null, said: String? = null) =
        TaskState.Running(step, note, tool, progress = progress.state(step), reason = reason, narration = said)

    private fun take(step: Int, reply: ModelReply, used: ChatModel, asked: Long): Reply {
        val waited = loop.caller.lastRetryWaitMs
        val text = end.readProgress(reply, step)
        talk.addAnswer(reply, used, text)
        val calls = ReplyCalls(reply.parts) { progress.acceptParsed(it, step) }
        val tool = calls.action?.name
        note = text.ifEmpty { tool ?: note }
        val at = loop.now()
        loop.show(running(step, tool, reasonOf(calls), said(calls, text)).copy(preview = tools.secrets.fill(text).takeIf { loop.streamReplies && calls.isEmpty && it.isNotEmpty() }))
        val roles = loop.caller.recordRoles
        return Reply(calls, text, reply.stopReason == StopReason.MaxTokens) { args ->
            loop.emit(end.record(step, reply, used, text, tool, args, at, at - asked - waited, waited).copy(model = used.name.takeIf { roles }))
        }
    }

    private fun reasonOf(calls: ReplyCalls) = calls.action?.let { tools.callReason(it.name, parseArgs(it.argsJson)) }

    /** What the model said along with a call. */
    private fun said(calls: ReplyCalls, text: String) = text.takeIf { !calls.isEmpty && it.isNotEmpty() }

    // ---- an answer without an action

    private suspend fun answer(step: Int, r: Reply): TaskState? {
        r.record(null)
        cutOffCalls = 0
        if (!r.calls.isEmpty) {
            talk.history += r.calls.results()
            return if (++reportsOnly >= PATIENCE) StopRules.noAnswer() else null
        }
        track.after(null, ok = false, guard = false, changed = null, recovery = false, app = null)
        if (talk.goOnAfterAnswer()) return null
        if (r.text.isEmpty() || r.cut) {
            talk.tell(TurnPolicy.afterEmpty(!told.add(Once.Empty), truncated = r.text.isNotEmpty()) ?: return StopRules.noAnswer())
            return null
        }
        told -= Once.Empty
        val leaked = LeakedToolCall.find(r.text, allTools) ?: LeakedToolCall.unknown(r.text)
        if (leaked != null) {
            if (!told.add(Once.CallAsText)) return StopRules.toolCallAsText()
            loop.emit(RunEvent.State(loop.now(), "tool_call_as_text", RunEvent.clip(leaked)))
            talk.tell(TurnPolicy.leakedToolCall(leaked))
            return null
        }
        val objection = objection(r.text)
        if (objection != null) { talk.tell(objection); return null }
        val result = (if (onlyTalked()) end.onlyTalked(r.text, step, progress.plan.takeUnless { it.complete }?.open.orEmpty().map { it.value }) else null)
            ?: end.conclude(r.text, step, facts(), mayAskAgain = true) ?: return null
        if (talk.close()) return result
        talk.goOnAfterAnswer()
        return null
    }

    /** Told that nothing was done, and still nothing was. */
    private fun onlyTalked() = !loop.handsOn && Once.NothingDone in told

    private fun forgotToAct(): Boolean = !loop.handsOn && NothingDone.suspicious(
        talk.latestWords, open = progress.plan.criteria.isNotEmpty() && !progress.plan.complete,
        sentToWork = loop.provenance.origin == RunOrigin.Trigger || loop.deskNote != null || loop.deskWords.isNotEmpty(), lookedUp = acted,
    )

    /** Why an answer is not taken yet. */
    private suspend fun objection(text: String): Notice? {
        if (forgotToAct() && told.add(Once.NothingDone)) return TurnPolicy.nothingDone()
        owed()?.let { if (told.add(Once.FollowUp)) return TurnPolicy.followUp(it) }
        (loop.beforeAccept(text) as? BeforeAccept.Continue)?.let { return Notice(Feedback["before_accept_source"], it.note) }
        if (!loop.reviewFinalAnswer && facts().unreadChange && told.add(Once.ReadResult)) return Notice(
            "operation_result",
            "The result of the last action has not been read yet. Look at the current screen first to confirm the actual state, then answer; if it cannot be read, say so plainly.",
        )
        if (Once.Language !in told) ReplyLanguage.mismatch(talk.latestWords, text)?.let { told += Once.Language; return TurnPolicy.language(it) }
        return null
    }

    /** What the user allowed or answered, and nothing came of it. */
    private fun owed(): String? {
        val r = loop.confirmations?.granted ?: return answered?.let { Feedback.format("followup_answered", "prompt" to it.takeWhole(PROMPT_CHARS)) }
        val what = listOfNotNull(r.action.name, r.target.takeIf(String::isNotBlank), r.content.takeIf(String::isNotBlank)?.let { "\"$it\"" }).joinToString(" ")
        return Feedback.format("followup_approved", "action" to what)
    }

    // ---- an action

    private suspend fun act(step: Int, r: Reply, call: Part.ToolCall): TaskState? {
        val verb = tools.verb(call.name)
        told -= setOf(Once.Empty, Once.CallAsText)
        reportsOnly = 0
        acted = true
        answered = null
        end.carry(said(r.calls, r.text))
        if (verb !in LOOKUPS) loop.handsOn = true
        if (firstToolStep == null) firstToolStep = step
        if (verb !in WITH_USER) loop.stages?.planIfNeeded(talk.latestWords, loop.stagePlanner ?: loop.model)
        loop.trace?.toolStarted(step, call.name, call.id, loop.now())

        val steps = loop.flags.batchSteps && call.name == DO_STEPS_TOOL
        if ((steps || tools.composite(call.name)) && loop.confirmations?.hasGrant == true) return allowedStepFirst(step, r, call, verb)
        (if (steps) several(step, r, call, verb) else single(step, r, call, verb))?.let { return it.end }
        return if (progress.plan.complete) end.lastTurn(step + 1, facts(), Closeout.Completed) else null
    }

    /** Set when nothing more is to be done about a step. [end]: null when the task goes on with the next one. */
    private class Over(val end: TaskState?)

    /** The user allowed one certain step. It must not be taken for a whole row of them. */
    private fun allowedStepFirst(step: Int, r: Reply, call: Part.ToolCall, verb: Verb?): TaskState? {
        val content = fail("approved_step_first", AgentLoop.APPROVED_STEP_FIRST).content
        talk.history += r.calls.results(Part.ToolResult(call.id, content.toString(), isError = true))
        r.record(if (call.name == DO_STEPS_TOOL) BatchRunner.redactArgs(call.argsJson) else hidden(call))
        recorder.result(step, call.name, verb, content, JsonObject(emptyMap()), null, null, 0, "model", call.id)
        track.after(verb, ok = false, guard = false, changed = null, recovery = false, app = null)
        return null
    }

    private fun hidden(call: Part.ToolCall, secret: Boolean = true) = Redactor.args(tools.verb(call.name), call.argsJson, secretField = secret)

    private fun advice(verdicts: List<GuardVerdict>, typed: String?): String? {
        val version = guards.progressVersion
        val (next, advice) = StuckAdvice.next(stuck, StuckInput(verdicts, typed, talk.place?.name, progressed = version != progressSeen))
        progressSeen = version
        stuck = next
        return advice
    }

    private suspend fun several(step: Int, r: Reply, call: Part.ToolCall, verb: Verb?): Over? {
        sameAgain.reset()
        val (parsed, problem) = BatchRunner.parse(call.argsJson, tools.definitions().mapTo(HashSet()) { it.name }, tools.batchable())
        val mixed = parsed?.let { BatchRunner.mixedSurface(it, tools::surfaceOf) }
        val started = loop.now()
        var runner: BatchRunner? = null
        val exec = if (parsed == null || mixed != null) ToolExecution(buildJsonObject {
            put("ok", false); put("error", if (mixed != null) "mixed_surface" else "invalid_arguments"); put("message", mixed ?: problem); put("recoverable", true)
        }) else {
            loop.working(running(step, call.name, reasonOf(r.calls), said(r.calls, r.text)).copy(progress = RunProgress.Batch(parsed.size)))
            runner = BatchRunner(
                tools, guards, executor, steerWaiting = { talk.steered },
                noteVerdicts = { s, done, verdicts -> advice(verdicts, StuckAdvice.typedText(tools.verb(s.tool), parseArgs(s.argsJson), done?.content)) },
            )
            runner.run(parsed, call.id, step)
        }
        val tookMs = loop.now() - started
        val content = exec.content
        val isError = content["ok"] != JsonPrimitive(true)
        talk.addResult(r.calls, call, content, isError, exec.observations)
        // The model decides on what it sees now, not on what a step in the middle saw.
        if (runner != null && ranAny(content)) tools.lookNow()?.let { now ->
            val screen = Feedback.format("batch_view_note", "screen" to ScreenElementTable.text(now.content, loop.flags.tablesAtBirth))
            talk.history += Message(Role.User, listOfNotNull(Part.Text(screen), now.image?.let { tools.modelImage(it, now.imageId) }), Author.Ezer)
        }
        r.record(BatchRunner.redactArgs(call.argsJson))
        val shot = exec.frame?.let { recorder.nextShot() to it }
        loop.emit(RunEvent.ToolResult(
            loop.now(), step, call.name, RunEvent.clipResult(Redactor.text(content.toString())), exec.changed, shot?.first, tookMs, waitMs = runner?.waitedMs ?: 0, callId = call.id,
        ))
        exec.place?.let { talk.place = it }
        val byUser = content["error"] == JsonPrimitive("confirmation_required") || content["reason"] == JsonPrimitive(BatchRunner.NEW_MESSAGE)
        track.after(verb, !isError || byUser, runner?.verdicts?.isNotEmpty() == true || "advice" in content, exec.changed, false, exec.place?.name)
        if (isError) track.markRecovery()
        if (shot != null) keepPicture(step, shot.first, shot.second, exec.place)
        return guards.stop?.let { Over(StopRules.guard(it)) }
    }

    private fun ranAny(content: JsonObject) = (content["steps"] as? JsonArray).orEmpty().any { (it as? JsonObject)?.get("executed") != JsonPrimitive(false) }

    private fun keepPicture(step: Int, id: Int, png: ByteArray, at: Place?) {
        loop.record { loop.sink.media(id, png) }
        end.media.getOrPut(step) { mutableListOf() } += id
        loop.emit(RunEvent.Media(loop.now(), id, step, RunEvent.placeLabel(at)))
    }

    private suspend fun single(step: Int, r: Reply, call: Part.ToolCall, verb: Verb?): Over? {
        val args = parseArgs(call.argsJson)
        val running = running(step, call.name, reasonOf(r.calls), said(r.calls, r.text))
        loop.resumesAt(running)
        val talking = Talking(step, r, call, verb, args, running)
        val ran = when (val outcome = executor.run(call, Origin.Model(step), talking)) {
            is ActionOutcome.Cancelled -> return Over(TaskState.Cancelled)
            is ActionOutcome.Refused -> return refused(outcome, verb)
            is ActionOutcome.Ran -> outcome
        }
        val exec = ran.exec
        val failed = (exec.content["ok"] as? JsonPrimitive)?.booleanOrNull == false
        val nothingNew = newData.after(verb, exec)
        if (nothingNew) loop.emit(RunEvent.State(loop.now(), "no_new_data", NewDataTracker.LIMIT.toString()))
        if (verb == Verb.HandToUser && args.text("reason") == AgentLoop.PAYMENT) paid = true
        recordExtras(verb, exec.content)
        exec.place?.let { talk.place = it }
        track.after(verb, !failed, ran.verdicts.isNotEmpty() || talking.advice != null, exec.changed, false, exec.place?.name)
        if (sameAgain.feed(verb, !failed)) {
            talk.tell(AgentLoop.EACH_LOOP_SOURCE, Feedback.format("loop.repeating_items", "count" to EachLoopDetector.REPEATS))
            track.markRecovery()
        }
        ran.shotId?.let { id -> ran.picture?.let { keepPicture(step, id, it, talk.place) } }

        ended(exec, verb, failed, call)?.let { return it }

        if (exec.images.isNotEmpty()) {
            val offScreen = tools.offScreen(call.name)
            val images = exec.images.mapIndexed { i, png -> tools.modelImage(png, exec.imageIds.getOrNull(i).takeIf { !offScreen }) }
            talk.history += Message(Role.User, listOf(Part.Text(NoticePolicy.imageNote(verb, offScreen))) + images, Author.Ezer)
        }
        talk.lookUp(verb, exec.place, !failed)
        return if (nothingNew && !progress.plan.complete) Over(end.lastTurn(step + 1, facts(), Closeout.NoNewData)) else null
    }

    private fun refused(outcome: ActionOutcome.Refused, verb: Verb?): Over {
        guards.stop?.let { return Over(StopRules.guard(it)) }
        // Blocked by the user's own rules, or by the user's hand. That says nothing about how well the model does.
        val byUser = AppAccessDenied.isAppAccessCode(outcome.code) || outcome.code == ManualControl.CHANGED
        track.after(verb, ok = false, guard = !byUser && outcome.before.isNotEmpty(), changed = null, recovery = false, app = null)
        return Over(null)
    }

    /** Whether the task is over with this action. */
    private suspend fun ended(exec: ToolExecution, verb: Verb?, failed: Boolean, call: Part.ToolCall): Over? {
        val gaveUp = exec.outcome is Outcome.Failure
        // It says the task cannot be done although the last action went through.
        val doubtful = gaveUp && verb == Verb.EndNotDone && changed && Once.EndAfterChange !in told
        if (verb != Verb.EndNotDone && (failed || exec.committed)) changed = !failed
        val stop = guards.stop ?: executor.offScreenStop
        val result = StopRules.afterAction(exec.outcome, stop) ?: return null
        if (stop == null && doubtful) {
            told += Once.EndAfterChange
            loop.emit(RunEvent.State(loop.now(), "end_not_done_questioned", call.name))
            talk.tell(AgentLoop.END_QUESTION_SOURCE, Feedback["loop.end_not_done_after_change"])
            return Over(null)
        }
        if (stop == null && gaveUp && !talk.close()) { talk.takeSteers(); return Over(null) }
        return Over(result)
    }

    private fun recordExtras(verb: Verb?, content: JsonObject) {
        fun emit(e: RunEvent) = loop.emit(e)
        val ok = content["ok"] == JsonPrimitive(true)
        if (ok && verb == Verb.HandleObstacle) content.text("kind")?.let { emit(RunEvent.Barrier(loop.now(), it)) }
        GuideRecommender.viewedPersonal(verb, content)?.let { emit(RunEvent.SkillUsed(loop.now(), it, "viewed")) }
        if (ok && verb == Verb.MemorySave) emit(RunEvent.MemorySaved(loop.now(), content.text("id").orEmpty(), content.text("kind").orEmpty(), content.text("status").orEmpty()))
    }

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    /** Brings in the user where an action needs them, and tells the model what came of it. */
    private inner class Talking(
        val step: Int, val r: Reply, val call: Part.ToolCall, val verb: Verb?, val args: JsonObject, val running: TaskState.Running,
    ) : FollowUp {
        var advice: String? = null
            private set
        private var waits = false

        override suspend fun resolve(exec: ToolExecution): ToolExecution? {
            val first = exec.outcome
            val now = if (first is Outcome.Confirm) loop.user.confirm(first, step, running) else exec
            val outcome = now.outcome
            waits = outcome is Outcome.Input || outcome is Outcome.Takeover
            // It may take long. Until then the record already says what the model wants.
            if (waits) r.record(hidden(call))
            return when (outcome) {
                is Outcome.Input -> loop.user.input(outcome, running).also { if (it.content["ok"] == JsonPrimitive(true)) answered = outcome.prompt }
                is Outcome.Takeover -> loop.user.takeover(outcome, running)
                else -> now
            }
        }

        override suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>): Presented {
            val hint = advice(verdicts, StuckAdvice.typedText(verb, args, exec.content)).also { advice = it }
            val more = listOfNotNull(verdicts.takeIf { it.isNotEmpty() }?.let { v -> "guard" to JsonArray(v.map(GuardVerdict::toJson)) }, hint?.let { "advice" to JsonPrimitive(it) })
            val content = if (more.isEmpty()) exec.content else JsonObject(exec.content + more)
            fun flag(name: String) = (exec.content[name] as? JsonPrimitive)?.booleanOrNull
            talk.addResult(r.calls, call, content, flag("ok") == false, exec.observations)
            if (!waits) r.record(hidden(call, flag("secret") != false))
            return Presented(exec, content)
        }

        override fun refused(content: JsonObject) {
            talk.history += r.calls.results(Part.ToolResult(call.id, content.toString(), isError = true))
            r.record(hidden(call))
        }

        override suspend fun approve(request: ConfirmationRequest, taskWide: Boolean, byMode: Boolean): ToolExecution =
            loop.user.confirm(Outcome.Confirm(request, request.app, taskWide, payment = false, byMode), step, running)
    }

    companion object {
        private const val PATIENCE = 3
        private const val PROMPT_CHARS = 200
        private val WITH_USER = setOf(Verb.AskUser, Verb.AskForList, Verb.RequestConfirmation, Verb.HandToUser)

        /** Looking these up is still only talk. */
        private val LOOKUPS = setOf(Verb.MemorySearch, Verb.KnowledgeSearch, Verb.KnowledgeRead, Verb.SkillSearch, Verb.SkillRead, Verb.HistoryRead, Verb.NoticesRead)

        suspend fun start(loop: AgentLoop, raw: String, earlier: List<Turn>, inbox: RunInbox?, mayReplay: Boolean): TaskSteps {
            val clock = StartClock(loop::now)
            val opening = TaskOpening.read(loop, raw, earlier, clock)
            loop.tools.preload(opening.task, opening.priorTurns.lastOrNull()?.groups.orEmpty()).forEach { loop.emit(RunEvent.State(loop.now(), "tools_preloaded", it)) }
            val offer = ToolOffer(loop)
            val all = offer.recordPromptVersion()
            offer.refresh()
            clock.mark("tools")
            TaskOpening.write(opening)
            return TaskSteps(loop, opening, offer, all, inbox, clock, mayReplay)
        }
    }
}
