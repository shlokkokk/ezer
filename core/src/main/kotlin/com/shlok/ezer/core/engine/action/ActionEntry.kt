package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.action.FollowUp
import com.shlok.ezer.core.action.Origin
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.ToolRunner
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.tool.ToolExecution
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * The one way in for every step that can change something, whoever asks for it. The order of the checks is the contract: the first one that
 * says no gives the answer. One step at a time: a second one waits, so two cards or two sends are never open together.
 */
class ActionEntry(
    private val tools: ToolDesk,
    private val screens: ScreenDesk,
    private val watch: StepWatch,
    private val people: RecipientCheck,
    private val gate: ConfirmationGate?,
    private val approvals: ApprovalSettings,
    private val run: RunProvenance,
    private val secrets: SecretText,
    val log: StepLog,
    /** Waits until the phone is unlocked and the right app is in front. */
    private val ready: suspend () -> Unit = {},
    private val ownPackage: String? = null,
    private val gap: SendGap = SendGap.Off,
    private val stopped: () -> Boolean = { false },
) {
    private val turn = Mutex()
    private val unclear = UnclearSteps()
    private val consent = Consent(StepJudge(screens, ownPackage, unclear::has), gate, approvals, run, people, screens, log, secrets, stopped)
    private val maker = StepMaker(tools, screens, watch, people, gap, unclear, log)

    val confirms: Boolean get() = gate != null

    /** Marks the work under [turn], so that a tool which runs others without saying so fails at once and does not wait for itself. */
    private class Inside(val entry: ActionEntry) : AbstractCoroutineContextElement(Inside) { companion object Key : CoroutineContext.Key<Inside> }

    private sealed interface Prepared {
        class Go(val step: Step, val judged: Judged, val waitedMs: Long) : Prepared
        class Done(val outcome: StepOutcome) : Prepared
    }

    suspend fun run(call: Part.ToolCall, origin: Origin, followUp: FollowUp = FollowUp.NONE): StepOutcome {
        check(currentCoroutineContext()[Inside]?.entry !== this) { "${call.name} was called by a tool that does not say that it runs others" }
        val rules = CallerRules.of(origin)
        val tool = tools.find(call.name)
        val outcome = when {
            tool == null -> alone { unknown(call, rules, origin.step) }
            // Its own steps come back here one by one, so it must not keep the turn.
            tool.boundsItself -> when (val p = alone { prepare(call, tool, rules, origin.step, followUp) }) {
                is Prepared.Done -> p.outcome
                is Prepared.Go -> maker.make(p.step, p.judged).let { made -> alone { maker.finish(p.step, p.judged, made, p.waitedMs) } }
            }
            else -> alone {
                when (val p = prepare(call, tool, rules, origin.step, followUp)) {
                    is Prepared.Done -> p.outcome
                    is Prepared.Go -> maker.finish(p.step, p.judged, maker.make(p.step, p.judged), p.waitedMs)
                }
            }
        }
        if (outcome is StepOutcome.Refused && rules.recordsRefusals) log.result(origin.step, rules.source, call, tool?.verb, ToolExecution(outcome.content))
        return if (outcome is StepOutcome.Ran) answered(outcome, call, tool, rules, origin.step, followUp) else outcome
    }

    private suspend fun <T> alone(block: suspend () -> T): T = turn.withLock { withContext(Inside(this)) { block() } }

    /** What only the user can finish, such as a question the tool asked, and the words the model gets. */
    private suspend fun answered(
        ran: StepOutcome.Ran, call: Part.ToolCall, tool: EngineTool?, rules: CallerRules, number: Int, followUp: FollowUp,
    ): StepOutcome {
        fun record(exec: ToolExecution) = log.result(number, rules.source, call, tool?.verb, exec, ran.shotId, ran.durationMs)
        val exec = followUp.resolve(ran.exec) ?: return StepOutcome.Cancelled(ran.before, ran.happened).also { record(ToolExecution(StepWords.cancelled(ran.happened))) }
        record(exec)
        val shown = followUp.present(exec, ran.verdicts)
        return StepOutcome.Ran(shown.exec, ran.before, ran.after, shown.content, ran.durationMs, ran.shotId, ran.picture, ran.seen, ran.happened)
    }

    private suspend fun unknown(call: Part.ToolCall, rules: CallerRules, number: Int): StepOutcome {
        if (stopped()) return StepOutcome.Cancelled(emptyList())
        val exec = tools.run(call, number)
        log.made(number, rules.source, call, exec, sent = false, Happened.No)
        return explained(exec, emptyList())
    }

    /** Not made, but no decision against it either: the model gets told what to do differently. */
    private fun explained(exec: ToolExecution, before: List<GuardVerdict>) =
        StepOutcome.Ran(exec, before, emptyList(), exec.content, 0, null, null, null, Happened.No)

    private suspend fun prepare(given: Part.ToolCall, tool: EngineTool, rules: CallerRules, number: Int, followUp: FollowUp): Prepared {
        var call = given
        var args = ToolArgs.parseOrNone(call.argsJson)
        var before = emptyList<GuardVerdict>()
        fun done(content: ToolExecution) = Prepared.Done(explained(content, before))
        fun refused(code: String, content: JsonObject): Prepared {
            followUp.refused(content)
            return Prepared.Done(StepOutcome.Refused(code, content, before))
        }

        // 1 and 2: the user's own hands, then Stop.
        try { screens.handsOff(tool) } catch (e: ManualControl.Interrupted) { return refused(ManualControl.CHANGED, StepWords.manual(e)) }
        if (stopped()) return Prepared.Done(StepOutcome.Cancelled(before))
        // 3 to 5: the right screen, an app that may be used, one exact target.
        screens.wrongScreen(tool, args)?.let { return done(it) }
        var note: JsonObject? = null
        try {
            screens.access(tool, args, after = false)
            when (val named = screens.named(tool, args)) {
                null -> Unit
                is Named.Unclear -> return done(named.answer)
                is Named.Found -> { args = named.args; note = named.note; call = call.copy(argsJson = args.toString()) }
            }
        } catch (e: AppAccessDenied) { return refused(e.code, StepWords.blockedApp(e, Happened.No)) }
        // 6: the guards.
        if (watch.stop != null) return refused("guard_stopped", StepWords.guardStopped())
        watch.usedUp(tool)?.let { return done(ToolExecution(it)) }
        before = watch.before(tool, args)
        call = watch.trimmed(tool, call, args)
        // 7: the phone and the app.
        if (tool.writesScreen && !rules.ownsReady) try { ready() }
        catch (e: ScreenRecoveryRequired) { return done(ToolExecution(StepWords.lockedMeanwhile())) }
        catch (e: TargetAppRestoreFailed) { return done(ToolExecution(StepWords.appNotBack(e.message.orEmpty()))) }
        // 8 to 10: the decision.
        val real = if (tool.verb in ToolRunner.WRITES_SECRETS) secrets.fill(args) as JsonObject else args
        val step = Step(call, tool, real, screens.aim(tool, real), rules, number, followUp, before, note)
        val go = when (val v = consent.decide(step)) { is Verdict.No -> return Prepared.Done(v.outcome); is Verdict.Go -> v }
        // 11 and 12: the gap between two sends, then the pause a person would make.
        val gapMs = maker.siteOf(go.judged)?.let { gap.waitBefore(it, log.now()) } ?: 0
        if (gapMs > 0 && waitOrSteer { delay(gapMs) } == null) return done(ToolExecution(StepWords.newMessage()))
        val pause = if (tool.writesScreen) screens.pauseBefore(tool, go.judged.sends) else Pause()
        pause.stop?.let { return done(it) }
        val waitedMs = gapMs + pause.waitedMs
        val judged = if (go.judged.hit == null || waitedMs == 0L) go.judged else when (val v = consent.again(step, go.judged, go.agreed)) {
            is Verdict.No -> return Prepared.Done(v.outcome)
            is Verdict.Go -> v.judged
        }
        // 13: Stop once more, right before the step.
        currentCoroutineContext().ensureActive()
        if (stopped()) return Prepared.Done(StepOutcome.Cancelled(before))
        return Prepared.Go(step, judged, waitedMs)
    }
}
