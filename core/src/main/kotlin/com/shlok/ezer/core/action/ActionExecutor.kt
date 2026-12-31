package com.shlok.ezer.core.action

import com.shlok.ezer.core.tool.StepTimer
import com.shlok.ezer.core.run.record.StepTiming
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.safety.guard.PAGE_READ_VERBS
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.engine.safety.guard.GuardScope
import com.shlok.ezer.core.engine.safety.guard.elementsHash
import com.shlok.ezer.core.engine.safety.guard.resultFingerprint
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.effectiveWrite
import com.shlok.ezer.core.engine.screen.session.Described
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.tool.ActionPass
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.parseArgs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.safety.guard.OffScreenGuard
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.capability.Paced

class ActionExecutor(
    private val tools: ToolDispatcher,
    private val guards: OperationGuards,
    confirmations: ConfirmationGate?,
    private val gate: suspend () -> Unit,
    val recorder: ActionRecorder,
    
    private val offScreen: OffScreenGuard? = null,
    approvals: ApprovalSettings = ApprovalSettings.BALANCED,
    provenance: RunProvenance = RunProvenance(),
    selfPackage: String? = null,
    private val pacing: OutwardPacing = OutwardPacing.Off,
    private val onScreenAction: ((Verb?, JsonObject, ToolExecution) -> Unit)? = null,
    /** True once the user pressed Stop. A reply that comes late, a batch and a running script then start nothing more. */
    private val stopped: () -> Boolean = { false },
) {
    private val decision = ConfirmDecision(tools, confirmations, approvals, recorder = recorder, provenance = provenance, selfPackage = selfPackage)
    private val pass = ActionPass()

    
    val confirms: Boolean = confirmations != null

    
    val offScreenStop: GuardVerdict? get() = offScreen?.stop

    suspend fun run(call: Part.ToolCall, origin: Origin, followUp: FollowUp = FollowUp.NONE): ActionOutcome =
        run(call, origin, followUp, reads = null)

    
    private suspend fun run(call: Part.ToolCall, origin: Origin, followUp: FollowUp, reads: GuardScope?): ActionOutcome {
        val control = tools.manualControl ?: return runAutomatic(call, origin, followUp, reads)
        return try { control.plan(tools) { runAutomatic(call, origin, followUp, reads) } }
        catch (e: com.shlok.ezer.core.engine.run.ManualControl.Interrupted) {
            val content = buildJsonObject {
                put("ok", false); put("error", com.shlok.ezer.core.engine.run.ManualControl.CHANGED)
                put("message", e.message); put("executed", false)
            }
            if (origin.policy.recordsRefusal) followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, content, null, null, 0, origin.policy.source, call.id)
            ActionOutcome.Refused(com.shlok.ezer.core.engine.run.ManualControl.CHANGED, content, emptyList())
        }
    }

    private suspend fun runAutomatic(call: Part.ToolCall, origin: Origin, followUp: FollowUp, reads: GuardScope?): ActionOutcome {
        stayStopped()
        val args = parseArgs(call.argsJson)
        val offScreen = tools.offScreen(call.name)
        val verb = tools.verb(call.name)
        if (tools.misaimed(call.name, args) != null) {
            return ran(Step(call, args, origin, emptyList(), writing = false, offScreen, verb, null, followUp, reads))
        }
        tools.aim(call.name, args)
        try {
            return aimed(call, origin, followUp, reads, args, offScreen, verb)
        } catch (e: com.shlok.ezer.core.device.access.AppAccessDenied) {
            val content = buildJsonObject {
                put("ok", false); put("error", e.code); put("message", e.message); put("retryable", false)
                e.packageName?.let { put("package", it) }
            }
            if (origin.policy.recordsRefusal) followUp.refused(content)
            recorder.result(origin.step, call.name, verb, content, content, null, null, 0, origin.policy.source, call.id)
            return ActionOutcome.Refused(e.code, content, emptyList())
        } finally {
            tools.release(false)
        }
    }

    private suspend fun aimed(
        given: Part.ToolCall, origin: Origin, followUp: FollowUp, reads: GuardScope?, givenArgs: JsonObject, offScreen: Boolean, verb: Verb?,
    ): ActionOutcome {
        var call = given
        var args = givenArgs
        var note: JsonObject? = null
        tools.interfaces.checkAppAccess(tools.declared(call.name))
        when (val d = tools.interfaces.described(tools.declared(call.name), args)) {
            is Described.Failed -> return ran(Step(call, args, origin, emptyList(), writing = false, offScreen, verb, null, followUp, reads, preset = d.result))
            is Described.Resolved -> { args = d.args; call = call.copy(argsJson = d.args.toString()); note = d.note }
            null -> Unit
        }
        val policy = origin.policy
        val before = emptyList<GuardVerdict>()
        if (guards.stop != null) return refuse("guard_stopped", origin, before)
        val writing = tools.writesScreen(call.name)
        if (writing && !policy.gatedByCaller) try {
            gate()
        } catch (_: com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired) {
            val notice = ToolExecution(buildJsonObject {
                put("ok", false); put("error", "screen_changed_during_lock"); put("executed", false)
                put("message", "The phone locked and was unlocked while the task was running. This pending action was not executed. Read the current screen and verify whether the previous action already completed before taking another action.")
            })
            return ran(Step(call, args, origin, before, writing = false, offScreen, verb, null, followUp, reads, preset = notice))
        } catch (e: TargetAppRestoreFailed) {
            val failure = ToolExecution(buildJsonObject {
                put("ok", false); put("error", TargetAppRestoreFailed.CODE); put("message", e.message)
                put("package", e.packageName); put("executed", false); put("recoverable", true); put("counts_as_failure", false)
            })
            return ran(Step(call, args, origin, before, writing = false, offScreen, verb, null, followUp, reads, preset = failure))
        }
        var d = decision.judge(call.name, tools.filled(verb, args), origin)
        val declared = if (d is Decision.Required || d is Decision.Denied) tools.approvalRisk(call.name, tools.filled(verb, args)) else null
        // A batch or a script cannot show a card. It stops there, and the model does that step on its own.
        val byMode = (d as? Decision.Required)?.takeIf { it.byMode && policy.usesGrant }
        val ask = declared?.ask ?: byMode?.ask
        if (ask != null) {
            val hit = Irreversible(ask.action, ask.content)
            val answer = (if (d is Decision.Required) followUp.approve(ask, byMode?.taskWide ?: declared?.taskWide == true, byMode != null) else null)
                ?: return declined(call, args, origin, before, hit, ToolExecution(Refusals.unavailable()), followUp, "approval_unavailable")
            if (answer.content["ok"] != JsonPrimitive(true)) return declined(call, args, origin, before, hit, answer, followUp,
                if (answer.content["error"] == JsonPrimitive("approval_unavailable")) "approval_unavailable" else "confirmation_declined")
            d = decision.judge(call.name, tools.filled(verb, args), origin)
        }
        when (d) {
            is Decision.Required -> return blocked(call, args, origin, before, d.hit, null, followUp, d.byMode)
            is Decision.Mismatch -> return blocked(call, args, origin, before, d.hit, d.reason, followUp, d.byMode)
            is Decision.Preview -> return previewed(call, args, origin, before, d, followUp)
            is Decision.Denied -> return approvalUnavailable(call, args, origin, before, d.hit, followUp, d.byMode)
            Decision.Unresolved -> return refuse("target_unresolved", origin, before)
            Decision.OwnApp -> return ownApp(call, args, origin, before, followUp)
            is Decision.WrongPerson -> return notThere(call, args, origin, before, d.hit, Refusals.PERSON, Refusals.person(d.verdict), followUp)
            is Decision.OutsideTarget -> return notThere(call, args, origin, before, d.hit, Refusals.OUTSIDE, Refusals.outside(d.outside), followUp)
            else -> Unit
        }
        val site = decision.outwardSite
        val paced = site?.let { pacing.waitBefore(it, recorder.now()) }?.takeIf { it > 0 } ?: 0L
        if (paced > 0 && waitOrSteer { delay(paced) } == null) {
            return ran(Step(call, args, origin, before, writing = false, offScreen, verb, null, followUp, reads, preset = failCode(SKIPPED_FOR_NEW_MESSAGE)))
        }
        val screenPaced = writing && !offScreen && !tools.composite(call.name)
        val dwelt = if (screenPaced) tools.beforeWrite(call.name, outward = site != null) else Paced.NONE
        dwelt.stop?.let { stop ->
            return ran(Step(call, args, origin, before, writing = false, offScreen, verb, null, followUp, reads, preset = stop, pacedMs = paced + dwelt.waitMs))
        }
        stayStopped()
        if (writing) guards.noteAction()
        val step = Step(call, args, origin, before, writing, offScreen, verb, (d as? Decision.Traced)?.detail, followUp, reads, note = note,
            pacedMs = paced + dwelt.waitMs, idleScrolls = dwelt.idleScrolls, outward = site != null)
        site?.let(tools::outwardStart)
        var done = false
        try {
            val outcome = if (!policy.finishOnceStarted) ran(step) else {
                suspend fun finishAction() = withContext(NonCancellable) { ran(step) }
                tools.withScreenControl(call.name, successful = {
                    it is ActionOutcome.Ran && it.exec.content["ok"] != JsonPrimitive(false)
                }) { finishAction() }
            }
            if (screenPaced && outcome is ActionOutcome.Ran) tools.afterWrite(call.name, outcome.exec.content)
            if (site != null && outcome is ActionOutcome.Ran && outcome.exec.content["ok"] != JsonPrimitive(false)) {
                done = true
                pacing.noteDone(site, recorder.now())
            }
            return outcome
        } finally {
            site?.let { tools.outwardEnd(it, done) }
        }
    }

    private suspend fun stayStopped() {
        currentCoroutineContext().ensureActive()
        if (stopped()) throw CancellationException("The user stopped the task")
    }

    private class Step(
        val call: Part.ToolCall, val args: JsonObject, val origin: Origin, val before: List<GuardVerdict>, val writing: Boolean,
        val offScreen: Boolean, val verb: Verb?, val traced: String?, val followUp: FollowUp, val reads: GuardScope?,
        
        val preset: ToolExecution? = null,
        
        val note: JsonObject? = null,
        
        val pacedMs: Long = 0,
        
        val idleScrolls: Int = 0,
        
        val outward: Boolean = false,
    )

    private suspend fun ran(s: Step): ActionOutcome {
        val call = s.call
        val policy = s.origin.policy
        val n = s.origin.step
        val subVerdicts = mutableListOf<GuardVerdict>()
        val sub = if (tools.composite(call.name)) {
            val script = Origin.Script(n)
            val window = if (script.policy.isolatedReads) GuardScope(canStop = false) else null
            SubActions { c ->
                val o = run(c, script, FollowUp.NONE, window)
                subVerdicts += o.before
                if (o is ActionOutcome.Ran) subVerdicts += o.after
                o.execution()
            }
        } else null
        val started = recorder.now()
        val changes = tools.declaredRisk(call.name) != Risk.Read && (s.offScreen || ClassifiedRisk.changesState(s.verb))
        val mark = tools.ledgerMark()
        val timer = StepTimer()
        val raw = (s.preset ?: offScreen?.exhausted(call.name)?.let { ToolExecution(it) } ?: withContext(timer) { execute(s, sub) })
            .let { r -> s.note?.let { r.with(content = JsonObject(r.content + it)) } ?: r }
            .let { r -> if (s.pacedMs > 0) r.with(waitMs = r.waitMs + s.pacedMs) else r }
            .let { r -> if (s.idleScrolls > 0) r.with(record = JsonObject(r.record + ("idleScrolls" to JsonPrimitive(s.idleScrolls)))) else r }
        val failed = raw.content["ok"] == JsonPrimitive(false) && raw.changed != true
        if (changes && s.preset == null && !failed) recorder.noteChange(mark)
        val durationMs = recorder.now() - started
        val resolved = s.followUp.resolve(raw) ?: return ActionOutcome.Cancelled(s.before)
        tools.interfaces.checkAppAccess(tools.declared(call.name), after = true)

        val after = subVerdicts.toMutableList()
        after += if (s.offScreen) offScreen?.result(call.name, s.args, resolved.content).orEmpty() else guards.result(call.name, resolved.content)
        (resolved.content["effect"] as? JsonObject)?.takeIf { !s.offScreen }?.let { effect ->
            val kind = (effect["kind"] as? JsonPrimitive)?.content ?: return@let
            after += guards.effect(kind, (effect["treeBlind"] as? JsonPrimitive)?.booleanOrNull == true)
        }
        val elements = resolved.screenElements ?: resolved.content["elements"] as? JsonArray
        val beforeFrameProgress = guards.progressVersion
        elementsHash(elements)?.let { after += guards.frame("$n:${call.id}", it) }
        if (guards.progressVersion != beforeFrameProgress) after.removeAll { it.code == GuardCode.NoProgress }
        if (!s.offScreen) {
            if (s.verb in PAGE_READ_VERBS) {
                val fp = elementsHash(elements) ?: resultFingerprint(resolved.content)
                val beforeReadProgress = guards.progressVersion
                after += if (s.reads != null) guards.read(call.name, guards.firstSeen(fp, s.reads), s.reads, fp)
                else guards.read(call.name, guards.firstSeen(fp), fingerprint = fp)
                if (guards.progressVersion != beforeReadProgress) after.removeAll { it.code == GuardCode.NoProgress }
            } else if (s.writing && resolved.changed != false && resolved.content["ok"] == JsonPrimitive(true)) {
                guards.pageChanged()
            }
        }
        val (exec, content) = s.followUp.present(resolved, s.before + after)

        if (!s.offScreen) onScreenAction?.invoke(s.verb, s.args, exec)
        val screens = tools.interfaces.recent()
        tools.persons?.after(screens, s.args)
        if (!tools.composite(call.name)) tools.outside?.after(s.writing || tools.declaredRisk(call.name) != Risk.Read, s.args, content, screens, s.verb == Verb.PhoneDataRead)

        val picture = if (policy.frames == Frames.Caller && s.verb != Verb.ViewPastScreens && !s.offScreen) exec.image ?: exec.frame else null
        val shotId = when (policy.frames) {
            Frames.Caller -> picture?.let { recorder.nextShot() }
            Frames.WhenChanged -> (exec.image ?: exec.frame)?.takeIf { exec.changed != false }?.let(recorder::saveFrame)
            Frames.None -> null
        }
        recorder.result(n, call.name, s.verb, content, exec.record, exec.changed, shotId, durationMs, policy.source, call.id, exec.waitMs,
            timing = StepTiming(
                settleMs = timer.settleMs, typeMs = timer.typeMs, paceMs = exec.waitMs,
                readMs = timer.ms(StepTimer.Part.Read), shotMs = timer.ms(StepTimer.Part.Shot),
                ocrMs = timer.ms(StepTimer.Part.Ocr), gestureMs = timer.ms(StepTimer.Part.Gesture),
            ))
        if (recorder.savesScreens) exec.playback?.let { capture ->
            val beforeId = capture.before?.let(recorder::saveFrame)
            val afterId = capture.after?.let(recorder::saveFrame)
            recorder.event(RunEvent.TaskPlayback(recorder.now(), n, call.name, call.id, beforeId, afterId,
                capture.mark, exec.content["ok"] == JsonPrimitive(true), policy.source))
        }
        ActivityRecord.of(tools, call.name, s.args, exec, n, policy.source, call.id, recorder.now(), s.outward)?.let(recorder::event)
        if (policy.frames == Frames.WhenChanged && shotId != null) recorder.event(RunEvent.Media(recorder.now(), shotId, n, RunEvent.placeLabel(exec.place)))
        val seen = if (policy.routeTargets) routeTarget(call, s.verb, s.origin, exec) else null
        s.traced?.let { recorder.event(RunEvent.State(recorder.now(), "gate_unresolved", "${call.name} $it")) }
        return ActionOutcome.Ran(exec, s.before, after, content, durationMs, shotId.takeIf { picture != null }, picture, seen)
    }

    private suspend fun execute(s: Step, sub: SubActions?): ToolExecution {
        val call = if (s.offScreen && offScreen != null) offScreen.capTimeout(s.call, s.args) else s.call
        val cap = s.origin.policy.actionCapMs
        if (tools.boundedInside(call.name)) return tools.execute(call, pass, s.origin.step, sub)
        return withTimeoutOrNull(cap) { tools.execute(call, pass, s.origin.step, sub) } ?: ToolExecution(buildJsonObject {
            put("ok", false); put("error", "action_timeout"); put("message", "the action did not finish within ${cap / 1000} s; read the screen before going on")
        })
    }

    
    private suspend fun routeTarget(call: Part.ToolCall, verb: Verb?, origin: Origin, exec: ToolExecution): ScreenSnapshot? {
        if (!tools.captureTargets || tools.index[call.name]?.routable != true) return null
        val secret = (exec.content["secret"] as? JsonPrimitive)?.booleanOrNull != false
        val args = Redactor.args(verb, call.argsJson, secret)
        val effective = effectiveWrite(verb, exec.content)
        val source = origin.policy.source
        val none = Anchors(null, emptyList())
        val ui = tools.interfaces
        val captured = ui.lastActionTarget()
        if (captured == null) {
            if (effective) recorder.event(RunEvent.ActionTarget(recorder.now(), origin.step, call.name, args, null, none, none, true,
                callId = call.id, source = source, incomplete = true))
            return null
        }
        val seen = if (effective) ui.peek() else null
        val after = seen?.let(ui::anchorsAfter) ?: none
        recorder.event(RunEvent.ActionTarget(recorder.now(), origin.step, call.name, args, captured.first, captured.second, after, effective,
            callId = call.id, protected = ui.lastActionProtected(), source = source))
        return seen
    }

    
    private fun ownApp(call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, followUp: FollowUp): ActionOutcome {
        val content = Refusals.content(Refusals.OWN_APP, origin.policy.refusals, before, null, null)
        if (origin.policy.recordsRefusal) {
            followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(Refusals.OWN_APP, content, before)
    }

    private fun refuse(code: String, origin: Origin, before: List<GuardVerdict>) =
        ActionOutcome.Refused(code, Refusals.content(code, origin.policy.refusals, before, null, null), before)

    private fun previewed(
        call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, d: Decision.Preview, followUp: FollowUp,
    ): ActionOutcome {
        recorder.previewed(call.name, d.would)
        val content = Refusals.preview()
        if (origin.policy.recordsRefusal) {
            followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(Refusals.PREVIEW, content, before, d.hit)
    }

    
    private fun approvalUnavailable(
        call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, hit: Irreversible, followUp: FollowUp,
        byMode: Boolean,
    ): ActionOutcome {
        val code = "approval_unavailable"
        val content = if (byMode) Refusals.unavailable() else Refusals.content(code, origin.policy.refusals, before, hit, null)
        if (origin.policy.recordsRefusal) {
            followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(code, content, before, hit)
    }

    
    private fun declined(
        call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, hit: Irreversible, answer: ToolExecution, followUp: FollowUp,
        code: String,
    ): ActionOutcome {
        recorder.confirmation(hit, if (code == "confirmation_declined") "declined" else "denied")
        if (origin.policy.recordsRefusal) {
            followUp.refused(answer.content)
            recorder.result(origin.step, call.name, tools.verb(call.name), answer.content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(code, answer.content, before, hit)
    }

    /** It would go to somebody, or somewhere, the user did not mean. */
    private fun notThere(
        call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, hit: Irreversible, code: String, content: JsonObject, followUp: FollowUp,
    ): ActionOutcome {
        if (origin.policy.recordsRefusal) {
            followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(code, content, before, hit)
    }

    private fun blocked(
        call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, hit: Irreversible, reason: String?, followUp: FollowUp,
        byMode: Boolean,
    ): ActionOutcome {
        recorder.confirmation(hit, if (reason != null) "mismatch" else "required")
        val code = if (reason != null) "confirmation_mismatch" else "confirmation_required"
        val content = if (byMode) Refusals.askFirst(code, hit) else Refusals.content(code, origin.policy.refusals, before, hit, reason)
        if (origin.policy.recordsRefusal) {
            followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(code, content, before, hit)
    }
}
