package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.tool.ActionPass
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.capability.Paced
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.GuardScope
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.safety.guard.PAGE_READ_VERBS
import com.shlok.ezer.core.engine.safety.guard.elementsHash
import com.shlok.ezer.core.engine.safety.guard.resultFingerprint
import com.shlok.ezer.core.engine.screen.session.Described
import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.engine.tool.StepTimer
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.tool.worked
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.guard.OffScreenGuard
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.parseArgs
import com.shlok.ezer.core.tool.writesScreen
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import com.shlok.ezer.core.tool.Risk as ToolRisk

/**
 * The one way in for every step that can change something, whoever asks for it. The order of the checks is the contract: the first one that
 * says no gives the answer. One step at a time: a second one waits, so two cards or two sends are never open together.
 */
class ActionExecutor(
    private val tools: ToolDispatcher,
    private val guards: OperationGuards,
    confirmations: ConfirmationGate?,
    /** Waits until the phone is unlocked and the right app is in front. */
    private val gate: suspend () -> Unit,
    val recorder: ActionRecorder,
    /** Limits steps that need no screen, such as commands. */
    private val offScreen: OffScreenGuard? = null,
    approvals: ApprovalSettings = ApprovalSettings.BALANCED,
    provenance: RunProvenance = RunProvenance(),
    selfPackage: String? = null,
    private val pacing: OutwardPacing = OutwardPacing.Off,
    private val onScreenAction: ((Verb?, JsonObject, ToolExecution) -> Unit)? = null,
    /** True once the user pressed Stop. An answer that comes late, a batch and a running script then start nothing more. */
    private val stopped: () -> Boolean = { false },
) {
    private val decision = ConfirmDecision(tools, confirmations, approvals, recorder, provenance, selfPackage)
    private val records = StepRecords(tools, recorder)
    private val turn = Turns()

    val confirms: Boolean = confirmations != null
    private val pass = ActionPass()
    val offScreenStop: GuardVerdict? get() = offScreen?.stop

    /** One step on its way. [preset]: the answer, when it turned out before that the tool must not run. */
    private class Step(
        val call: Part.ToolCall, val args: JsonObject, val origin: Origin, val rules: CallerRules, val followUp: FollowUp, val reads: GuardScope?,
        val verb: Verb?, val offScreen: Boolean, val note: JsonObject? = null,
    )

    /** What was found out right before the tool runs. [place]: where it sends something to. */
    private class Ready(
        val preset: ToolExecution? = null, val writes: Boolean = false, val place: String? = null, val counts: Boolean = false, val unnamed: String? = null,
        val waitedMs: Long = 0, val idleScrolls: Int = 0,
    )

    private sealed interface Allowed {
        class Yes(val judged: ConfirmDecision.Judged) : Allowed
        class No(val outcome: ActionOutcome) : Allowed
    }

    suspend fun run(call: Part.ToolCall, origin: Origin, followUp: FollowUp = FollowUp.NONE): ActionOutcome = run(call, origin, followUp, null)

    private suspend fun run(call: Part.ToolCall, origin: Origin, followUp: FollowUp, reads: GuardScope?): ActionOutcome {
        val args = parseArgs(call.argsJson)
        val step = Step(call, args, origin, CallerRules.of(origin), followUp, reads, tools.verb(call.name), tools.offScreen(call.name))
        suspend fun byItself() = turn.take(sharing = tools.composite(call.name)) { aimed(step) }
        return try {
            tools.manualControl?.plan(tools) { byItself() } ?: byItself()
        } catch (e: ManualControl.Interrupted) {
            refused(step, ManualControl.CHANGED, Refusals.byHand(e), noted = JsonObject(emptyMap()))
        }
    }

    private suspend fun aimed(step: Step): ActionOutcome {
        goesOn()
        // The tool tells it itself, in words that fit.
        if (tools.misaimed(step.call.name, step.args) != null) return make(step, Ready())
        tools.aim(step.call.name, step.args)
        return try {
            checked(step)
        } catch (e: AppAccessDenied) {
            blocked(step, e, Happened.No)
        } finally {
            tools.release(false)
        }
    }

    private suspend fun goesOn() {
        currentCoroutineContext().ensureActive()
        if (stopped()) throw CancellationException("The user stopped the task")
    }

    private suspend fun checked(given: Step): ActionOutcome {
        val tool = tools.declared(given.call.name)
        tools.interfaces.checkAppAccess(tool)
        val step = when (val named = tools.interfaces.described(tool, given.args)) {
            null -> given
            is Described.Failed -> return make(given, Ready(preset = named.result))
            is Described.Resolved -> given.run {
                Step(call.copy(argsJson = named.args.toString()), named.args, origin, rules, followUp, reads, verb, offScreen, named.note)
            }
        }
        if (guards.stop != null) return ActionOutcome.Refused(Refusals.GUARD, Refusals.content(Refusals.GUARD, step.rules.tongue), emptyList())
        val writes = tools.writesScreen(step.call.name)
        if (writes && !step.rules.ownsReady) phoneNotReady()?.let { return make(step, Ready(preset = it)) }
        val judged = when (val a = permission(step)) {
            is Allowed.No -> return a.outcome
            is Allowed.Yes -> a.judged
        }
        val ready = inTurn(step, judged, writes)
        if (ready.preset != null) return make(step, ready)
        goesOn()
        if (writes) guards.noteAction()
        return made(step, ready)
    }

    private suspend fun phoneNotReady(): ToolExecution? = try {
        gate()
        null
    } catch (e: ScreenRecoveryRequired) {
        ToolExecution(Refusals.lockedMeanwhile())
    } catch (e: TargetAppRestoreFailed) {
        ToolExecution(Refusals.appNotBack(e))
    }

    /** Decides, asks the owner when that is needed, and then decides once more: minutes may have gone by. */
    private suspend fun permission(step: Step): Allowed {
        val name = step.call.name
        // The card and the decision need the real codes. The record gets the stand-ins.
        val real = tools.filled(step.verb, step.args)
        val first = decision.look(name, real, step.origin)
        val d = first.decision
        val own = if (d is Decision.Required || d is Decision.Denied) tools.approvalRisk(name, real) else null
        // A batch or a script cannot show a card. It stops there, and the model does that step on its own.
        val byMode = (d as? Decision.Required)?.takeIf { it.byMode && step.rules.asks }
        val card = own?.ask ?: byMode?.ask ?: return against(step, first)
        val hit = Irreversible(card.action, card.content)
        val answer = if (d is Decision.Required) step.followUp.approve(card, byMode?.taskWide ?: (own?.taskWide == true), byMode != null) else null
        if (answer?.content?.get("ok") == JsonPrimitive(true)) return against(step, decision.look(name, real, step.origin))
        val unasked = answer == null || answer.content["error"] == JsonPrimitive(Refusals.UNAVAILABLE)
        recorder.confirmation(hit, if (unasked) "denied" else "declined")
        return Allowed.No(refused(step, if (unasked) Refusals.UNAVAILABLE else Refusals.DECLINED, answer?.content ?: Refusals.unavailable(), hit))
    }

    private fun against(step: Step, judged: ConfirmDecision.Judged): Allowed {
        fun no(code: String, content: JsonObject, hit: Irreversible? = null) = Allowed.No(refused(step, code, content, hit))
        val tongue = step.rules.tongue
        return when (val d = judged.decision) {
            Decision.Clear, is Decision.Traced -> Allowed.Yes(judged)
            is Decision.Required -> notApproved(step, d.hit, null, d.byMode)
            is Decision.Mismatch -> notApproved(step, d.hit, d.reason, d.byMode)
            is Decision.Denied -> no(Refusals.UNAVAILABLE, if (d.byMode) Refusals.unavailable() else Refusals.content(Refusals.UNAVAILABLE, tongue, hit = d.hit), d.hit)
            is Decision.Preview -> {
                recorder.previewed(step.call.name, d.would)
                no(Refusals.PREVIEW, Refusals.preview(), d.hit)
            }
            Decision.OwnApp -> no(Refusals.OWN_APP, Refusals.content(Refusals.OWN_APP, tongue))
            Decision.Unresolved -> Allowed.No(ActionOutcome.Refused(Refusals.NAMELESS, Refusals.content(Refusals.NAMELESS, tongue), emptyList()))
            is Decision.WrongPerson -> no(Refusals.PERSON, Refusals.person(d.verdict), d.hit)
            is Decision.OutsideTarget -> no(Refusals.OUTSIDE, Refusals.outside(d.outside), d.hit)
        }
    }

    private fun notApproved(step: Step, hit: Irreversible, reason: String?, byMode: Boolean): Allowed {
        val code = if (reason == null) Refusals.REQUIRED else Refusals.MISMATCH
        recorder.confirmation(hit, if (reason == null) "required" else "mismatch")
        return Allowed.No(refused(step, code, if (byMode) Refusals.askFirst(code, hit) else Refusals.content(code, step.rules.tongue, hit = hit, reason = reason), hit))
    }

    /** [noted]: what the record gets besides the answer. */
    private fun refused(
        step: Step, code: String, content: JsonObject, hit: Irreversible? = null, happened: Happened = Happened.No,
        noted: JsonObject = tools.portRecord(step.call.name, step.args),
    ): ActionOutcome.Refused {
        if (step.rules.recordsRefusals) {
            step.followUp.refused(content)
            recorder.result(step.origin.step, step.call.name, step.verb, content, noted, null, null, 0, step.rules.source, step.call.id)
        }
        return ActionOutcome.Refused(code, content, emptyList(), hit, happened)
    }

    /** Nothing the tool read in there gets out. That does not take back a step that was made. */
    private fun blocked(step: Step, e: AppAccessDenied, happened: Happened) =
        refused(step, e.code, Refusals.blockedApp(e, happened), happened = happened, noted = JsonObject(emptyMap()))

    /** Waits as long as a person would: since the last send in the same place, and on this screen. */
    private suspend fun inTurn(step: Step, judged: ConfirmDecision.Judged, writes: Boolean): Ready {
        val name = step.call.name
        val place = judged.place
        val gapMs = place?.let { pacing.waitBefore(it, recorder.now()) } ?: 0
        if (gapMs > 0 && waitOrSteer { delay(gapMs) } == null) return Ready(preset = failCode(SKIPPED_FOR_NEW_MESSAGE))
        if (gapMs > 0 && !judged.still()) return Ready(preset = ToolExecution(Refusals.changedMeanwhile()), waitedMs = gapMs)
        val pause = if (movesScreen(step, writes)) tools.beforeWrite(name, outward = place != null) else Paced.NONE
        val waitedMs = gapMs + pause.waitMs
        pause.stop?.let { return Ready(preset = it, waitedMs = waitedMs) }
        val counts = place != null || tools.approvalRisk(name, step.args)?.let { it.level.outward && !it.quiet } == true
        return Ready(null, writes, place, counts, (judged.decision as? Decision.Traced)?.detail, waitedMs, pause.idleScrolls)
    }

    private fun movesScreen(step: Step, writes: Boolean) = writes && !step.offScreen && !tools.composite(step.call.name)

    private suspend fun made(step: Step, ready: Ready): ActionOutcome {
        val name = step.call.name
        ready.place?.let(tools::outwardStart)
        var sent = false
        try {
            suspend fun whole() = make(step, ready)
            val outcome = if (!step.rules.finishes) whole()
                else tools.withScreenControl(name, successful = { it is ActionOutcome.Ran && worked(it.exec) }) { withContext(NonCancellable) { whole() } }
            val ran = outcome as? ActionOutcome.Ran
            if (ran != null && movesScreen(step, ready.writes)) tools.afterWrite(name, ran.exec.content)
            sent = when (outcome) {
                is ActionOutcome.Ran -> worked(outcome.exec) || outcome.exec.content[Refusals.MAYBE] == JsonPrimitive(true)
                is ActionOutcome.Refused -> outcome.happened != Happened.No
                is ActionOutcome.Cancelled -> false
            }
            if (sent && ready.place != null) pacing.noteDone(ready.place, recorder.now())
            return outcome
        } catch (e: CancellationException) {
            if (ready.counts) recorder.event(RunEvent.State(recorder.now(), Refusals.MAYBE, name))
            throw e
        } finally {
            ready.place?.let { tools.outwardEnd(it, sent) }
        }
    }

    private fun worked(exec: ToolExecution) = exec.content["ok"] != JsonPrimitive(false)

    private suspend fun make(step: Step, ready: Ready): ActionOutcome {
        val name = step.call.name
        val number = step.origin.step
        val inner = mutableListOf<GuardVerdict>()
        val startedMs = recorder.now()
        val changes = tools.declaredRisk(name) != ToolRisk.Read && (step.offScreen || ButtonRisk.changes(step.verb))
        val mark = tools.ledgerMark()
        val timer = StepTimer()
        val raw = ready.preset ?: offScreen?.exhausted(name)?.let(::ToolExecution)
            ?: try { withContext(timer) { execute(step, ready.counts, innerSteps(step, inner)) } } catch (e: AppAccessDenied) {
                return blocked(step, e, if (ready.writes || changes) Happened.Maybe else Happened.No)
            }
        val exec = raw.with(
            content = step.note?.let { JsonObject(raw.content + it) } ?: raw.content,
            waitMs = raw.waitMs + ready.waitedMs,
            record = if (ready.idleScrolls > 0) JsonObject(raw.record + ("idleScrolls" to JsonPrimitive(ready.idleScrolls))) else raw.record,
        )
        if (changes && ready.preset == null && (exec.changed == true || worked(exec))) recorder.noteChange(mark)
        val durationMs = recorder.now() - startedMs
        val resolved = step.followUp.resolve(exec) ?: run {
            recorder.result(number, name, step.verb, Refusals.cancelled(), JsonObject(emptyMap()), null, null, durationMs, step.rules.source, step.call.id, exec.waitMs)
            return ActionOutcome.Cancelled(emptyList())
        }
        try { tools.interfaces.checkAppAccess(tools.declared(name), after = true) } catch (e: AppAccessDenied) {
            return blocked(step, e, if (ready.preset != null || !worked(resolved)) Happened.No else Happened.Yes)
        }
        val after = inner + watched(step, ready, resolved)
        val (shown, content) = step.followUp.present(resolved, after)
        if (!step.offScreen) onScreenAction?.invoke(step.verb, step.args, shown)
        heard(step, ready, content)
        val told = RanStep(step.call, step.args, step.verb, number, step.rules, shown, content, durationMs, ready.place != null, step.offScreen)
        val picture = records.ran(told, timer)
        val seen = records.forRoute(told)
        ready.unnamed?.let { recorder.event(RunEvent.State(recorder.now(), "gate_unresolved", "$name $it")) }
        return ActionOutcome.Ran(shown, emptyList(), after, content, durationMs, picture.shotId, picture.png, seen)
    }

    /** The steps of a tool that runs others. Each comes back through here and is judged on its own. */
    private fun innerSteps(step: Step, found: MutableList<GuardVerdict>): SubActions? {
        if (!tools.composite(step.call.name)) return null
        val origin = Origin.Script(step.origin.step)
        val reads = if (CallerRules.of(origin).polls) GuardScope(canStop = false) else null
        return SubActions { call ->
            val outcome = run(call, origin, FollowUp.NONE, reads)
            found += outcome.before + (outcome as? ActionOutcome.Ran)?.after.orEmpty()
            outcome.execution()
        }
    }

    private suspend fun execute(step: Step, counts: Boolean, inner: SubActions?): ToolExecution {
        val call = if (step.offScreen && offScreen != null) offScreen.capTimeout(step.call, step.args) else step.call
        suspend fun whole() = tools.execute(call, pass, step.origin.step, inner)
        if (tools.boundedInside(call.name)) return whole()
        val limitMs = step.rules.limitMs
        val exec = withTimeoutOrNull(limitMs) { whole() } ?: return ToolExecution(Refusals.timedOut(limitMs, counts))
        return if (counts && exec.content["error"] == JsonPrimitive(BROKE_OFF)) exec.with(content = Refusals.unclear(exec.content)) else exec
    }

    /** What the guards say afterwards. New things on the screen take back what was just said about a task that does not get on. */
    private fun watched(step: Step, ready: Ready, exec: ToolExecution): List<GuardVerdict> {
        val name = step.call.name
        val content = exec.content
        val found = (if (step.offScreen) offScreen?.result(name, step.args, content).orEmpty() else guards.result(name, content)).toMutableList()
        fun look(note: () -> List<GuardVerdict>) {
            val before = guards.progressVersion
            found += note()
            if (guards.progressVersion != before) found.removeAll { it.code == GuardCode.NoProgress }
        }

        val effect = (content["effect"] as? JsonObject)?.takeIf { !step.offScreen }
        (effect?.get("kind") as? JsonPrimitive)?.content?.let { found += guards.effect(it, (effect["treeBlind"] as? JsonPrimitive)?.booleanOrNull == true) }
        val screen = elementsHash(exec.screenElements ?: content["elements"] as? JsonArray)
        if (screen != null) look { guards.frame("${step.origin.step}:${step.call.id}", screen) }
        if (step.offScreen) return found
        if (step.verb in PAGE_READ_VERBS) look {
            val seen = screen ?: resultFingerprint(content)
            if (step.reads == null) guards.read(name, guards.firstSeen(seen), fingerprint = seen) else guards.read(name, guards.firstSeen(seen, step.reads), step.reads, seen)
        } else if (ready.writes && exec.changed != false && content["ok"] == JsonPrimitive(true)) guards.pageChanged()
        return found
    }

    /** What was written and read, for the checks of where the next message goes. */
    private fun heard(step: Step, ready: Ready, content: JsonObject) {
        val name = step.call.name
        val screens = tools.interfaces.recent()
        tools.persons?.after(screens, step.args)
        if (!tools.composite(name)) tools.outside?.after(ready.writes || tools.declaredRisk(name) != ToolRisk.Read, step.args, content, screens, step.verb == Verb.PhoneDataRead)
    }

    private companion object {
        const val BROKE_OFF = "operation_failed"
    }
}

/** Lets one step at a time through. A step that a running one makes itself goes with it. */
internal class Turns {
    private val lock = Mutex()

    private inner class Mine : AbstractCoroutineContextElement(Key) {
        val of = this@Turns
    }

    private object Key : CoroutineContext.Key<Mine>

    /** [sharing]: it only passes other steps on, each of which takes its own turn. */
    suspend fun <T> take(sharing: Boolean, block: suspend () -> T): T =
        if (sharing || currentCoroutineContext()[Key]?.of === this) block() else lock.withLock { withContext(Mine()) { block() } }
}
