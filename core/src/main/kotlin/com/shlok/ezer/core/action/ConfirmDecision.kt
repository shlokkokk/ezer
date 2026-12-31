package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector
import com.shlok.ezer.core.safety.gate.Permit
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.tool.ToolDispatcher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.person.Outside
import com.shlok.ezer.core.person.OutsideGuard
import com.shlok.ezer.core.person.PersonGuard
import com.shlok.ezer.core.person.PersonVerdict
import com.shlok.ezer.core.run.RunProvenance

sealed interface Decision {
    
    data object Clear : Decision
    
    data class Traced(val detail: String) : Decision
    
    data object Unresolved : Decision
    
    /** [byMode]: only asked about because the owner wants to be asked first. [taskWide]: one answer may stand for the whole task. */
    data class Required(
        val hit: Irreversible, val ask: ConfirmationRequest? = null, val taskWide: Boolean = false, val byMode: Boolean = false,
    ) : Decision
    
    data class Mismatch(val hit: Irreversible, val reason: String, val byMode: Boolean = false) : Decision
    
    data class Denied(val hit: Irreversible, val byMode: Boolean = false) : Decision

    /** [ApprovalMode.Preview]: [would] is what this step would have done. */
    data class Preview(val hit: Irreversible, val would: ConfirmationRequest) : Decision
    
    data object OwnApp : Decision

    /** It is not certain that this goes to the person the user means. */
    data class WrongPerson(val hit: Irreversible, val verdict: PersonVerdict) : Decision

    /** It would go somewhere only a text spoke of, not the user. */
    data class OutsideTarget(val hit: Irreversible, val outside: Outside) : Decision
}

class ConfirmDecision(
    private val tools: ToolDispatcher,
    private val confirmations: ConfirmationGate?,
    private val approvals: ApprovalSettings = ApprovalSettings.BALANCED,
    private val risks: RiskJudge = ClassifiedRisk,
    private val recorder: ActionRecorder? = null,
    private val provenance: RunProvenance = RunProvenance(),
    
    private val selfPackage: String? = null,
) {
    
    var outwardSite: String? = null
        private set

    /** No card was shown, because the owner trusts Ezer with this person or said yes for the whole task. What a card would have made visible is then checked. */
    private var byTrust = false

    
    suspend fun judge(tool: String, args: JsonObject, origin: Origin): Decision {
        outwardSite = null
        byTrust = false
        val policy = origin.policy
        val target = tools.gateTarget(tool)
        val aim = tools.interfaces.actionTarget(tools.declared(tool), args)
        val checked = aim.args
        if (ownApp(tool, args, aim.aimed)) return Decision.OwnApp
        outside(Irreversible(IrrevAction.other, tool)) { it.link(checked, policy.usesGrant) }?.let { return it }
        val mode = ApprovalPolicy.modeOf(approvals.mode(), provenance)
        if (mode == ApprovalMode.Preview) stays(tool, checked)?.let { return it }
        // A preview shows what asking first would show.
        val asksFirst = provenance.ownerTask && mode <= ApprovalMode.Ask
        val words = if (asksFirst) tools.askFirst(tool, checked) else null
        tools.recipient(tool, checked)?.let { to ->
            person(Irreversible(IrrevAction.send, to.number)) { guard ->
                guard.check(to.number, to.app, to.text, policy.usesGrant).also {
                    if (it.allowsText()) (words ?: tools.approvalRisk(tool, checked)?.ask)?.let { ask -> confirmations?.allowExactly(ask) }
                }
            }?.let { return it }
        }
        ApprovalPolicy.declared(tools.approvalRisk(tool, checked), words)?.let { declared ->
            approve(tool, checked, origin, null, declared, null, null, null) { words ?: AskWords.ofTool(tools.label(tool) ?: tool, tool, checked) }?.let { return it }
            // A card has shown where it goes. Without one, the user has to have named it.
            val to = tools.recipient(tool, checked)
            if (!declared.level.outward || declared.quiet || !byTrust && (asksFirst || cards(declared))) return Decision.Clear
            return outside(Irreversible(IrrevAction.send, to?.number ?: tool)) { it.tool(to?.number, checked, to?.text.orEmpty(), policy.usesGrant) } ?: Decision.Clear
        }
        if (confirmations == null && !policy.judgeWithoutGate && !asksFirst) return Decision.Clear
        val verb = tools.verb(tool)
        val typing = if (verb == Verb.TypeText) (args["text"] as? JsonPrimitive)?.contentOrNull else null
        if (!IrreversibleDetector.needsCheck(target, args)) return Decision.Clear
        val snap = aim.aimed
        val fresh = aim.now()
        if (ownApp(tool, args, fresh)) return Decision.OwnApp
        val seen = aim.seen
        val hit = IrreversibleDetector.classify(target, checked, snap, fresh)
        val risk = risks.assess(verb, hit) { fresh ?: snap }
        outwardSite = outward(hit, fresh ?: snap)
        val shown = fresh ?: snap
        if (hit?.action == IrrevAction.send && shown != null) person(hit) { guard ->
            val text = AskWords.written(shown, typing)
            val first = guard.check(shown, text, policy.usesGrant)
            // The user may have taken minutes to answer: another chat can be open by now.
            val now = if (first != PersonVerdict.Go(chose = true)) first else aim.now()?.let { guard.check(it, text, mayAsk = false) } ?: first
            if (asksFirst && first.allowsText() && now is PersonVerdict.Go) confirmations?.allowOnce(AskWords.ofScreen(hit, shown, typing))
            now
        }?.let { return it }
        approve(tool, checked, origin, hit, risk, fresh ?: snap, typing, seen) { AskWords.ofScreen(it, fresh ?: snap, typing) }?.let { return it }
        if ((hit?.action == IrrevAction.send || hit?.action == IrrevAction.submit) && shown != null && (!asksFirst || byTrust)) {
            val text = AskWords.written(shown, typing)
            outside(hit) { guard ->
                guard.screen(shown, text, policy.usesGrant, message = hit.action == IrrevAction.send) ?: aim.now()?.takeIf { AskWords.written(it, typing) != text }?.let { Outside(AskWords.title(it.elements).orEmpty(), answered = false) }
            }?.let { return it }
        }
        if (hit != null || !IrreversibleDetector.unresolved(target, checked, snap, fresh)) return Decision.Clear
        if (asksFirst && !policy.refuseUnresolved) {
            approve(tool, checked, origin, null, Risk(ActionRisk.Unknown), fresh ?: snap, typing, seen) { AskWords.ofUnknownSpot(fresh ?: snap) }?.let { return it }
        }
        return if (policy.refuseUnresolved) Decision.Unresolved else Decision.Traced(unresolvedDetail(args, aim.readAgeMs, fresh != null))
    }

    
    private fun outward(hit: Irreversible?, screen: ScreenSnapshot?): String? =
        if (hit?.action == IrrevAction.send || hit?.action == IrrevAction.submit) OutwardPacing.siteOf(screen?.packageName, screen?.web != null) else null

    
    private suspend fun person(hit: Irreversible, check: suspend (PersonGuard) -> PersonVerdict): Decision? =
        if (!provenance.ownerTask) null else tools.persons?.let { check(it) }?.takeIf { it !is PersonVerdict.Go }?.let { Decision.WrongPerson(hit, it) }

    private suspend fun outside(hit: Irreversible, check: suspend (OutsideGuard) -> Outside?): Decision? =
        if (!provenance.ownerTask) null else tools.outside?.let { check(it) }?.let { Decision.OutsideTarget(hit, it) }

    /** What only changes this phone, and would still be there after a preview. A purchase the model wants to ask about ends here too. */
    private fun stays(tool: String, args: JsonObject): Decision.Preview? {
        val verb = tools.verb(tool)
        fun arg(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val payment = verb == Verb.HandToUser && arg("reason") == "payment"
        if (verb !in STAYS && verb != Verb.RequestConfirmation && !payment || verb == Verb.ScheduleTask && arg("op") == "list") return null
        val action = if (payment) IrrevAction.pay else IrrevAction.entries.find { it.name == arg("action") && verb == Verb.RequestConfirmation } ?: IrrevAction.other
        val would = if (verb in STAYS) AskWords.ofTool(tools.label(tool) ?: tool, tool, args)
        else ConfirmationRequest(action, arg("target"), arg("content").ifEmpty { arg("item") }, arg("amount").ifEmpty { null }, arg("app"))
        return Decision.Preview(Irreversible(action, tool), would)
    }

    /** Whether the user saw a card about this step, with all of it. */
    private fun cards(risk: Risk) = ApprovalPolicy.decide(risk, provenance, approvals.mode()) == Approval.Ask

    /** The question about the person showed the whole text, so its answer is also the yes. For a plan the user may have given it beforehand. */
    private fun PersonVerdict.allowsText() = this is PersonVerdict.Go && (chose || planned && tools.sendsAllowed)

    
    private fun ownApp(tool: String, args: JsonObject, screen: ScreenSnapshot?): Boolean {
        val self = selfPackage ?: return false
        if (!tools.writesScreen(tool)) return false
        if (screen?.packageName == self) return true
        return listOf("package", "uri").any { k -> (args[k] as? JsonPrimitive)?.contentOrNull?.let { self in it } == true }
    }

    
    private fun approve(
        tool: String, checked: JsonObject, origin: Origin, hit: Irreversible?, risk: Risk, screen: ScreenSnapshot?,
        typing: String?, seen: String?, words: (Irreversible) -> ConfirmationRequest,
    ): Decision? {
        val policy = origin.policy
        val asked = hit ?: risk.ask?.let { Irreversible(it.action, it.content) } ?: Irreversible(IrrevAction.other,
            screen?.let { ClassifiedRisk.target(tools.verb(tool), checked, it) }?.name?.trim()?.takeIf { it.isNotEmpty() } ?: tool)
        fun audit(decision: String) {
            if (decision != "allowed" || risk.level.outward || risk.payment) recorder?.approval(origin, tool, asked, risk, decision)
        }
        val byMode = risk.ask == null && !risk.payment && provenance.ownerTask && ApprovalPolicy.modeOf(approvals.mode(), provenance) == ApprovalMode.Ask
        when (ApprovalPolicy.decide(risk, provenance, approvals.mode())) {
            Approval.Allow -> return null.also { audit("allowed") }
            Approval.Deny -> return Decision.Denied(asked, byMode).also { audit("denied") }
            Approval.Preview -> return Decision.Preview(asked, risk.ask ?: words(asked))
            Approval.Ask -> Unit
        }
        val ask = if (byMode) words(asked) else risk.ask
        val taskWide = if (byMode) AskWords.standsForTask(ask!!, screen) else risk.taskWide
        val required = Decision.Required(asked, ask, taskWide, byMode)
        val gate = confirmations?.takeIf { policy.usesGrant } ?: return required.also { audit("required") }
        if (taskWide && ask?.let(gate::allowsForTask) == true) return null.also { byTrust = byMode; audit("allowed") }
        if (byMode && taskWide && gate.trusts(ask!!)) return null.also { byTrust = true; audit("allowed") }
        if (byMode && AskWords.oneField(screen) && gate.takeListed(ask!!, screen)) return null.also { audit("allowed") }
        // The model may have asked on its own before. That approval is checked against the screen, as in the other modes.
        val exact = ask?.takeIf { !byMode || hit == null || gate.granted == it }
        val permit = exact?.let { gate.permitsExactly(it, origin.step) } ?: gate.permits(asked, screen, origin.step, typing, listOfNotNull(seen))
        return when (val p = permit) {
            Permit.Allowed -> null.also { audit("allowed") }
            Permit.NoGrant -> required.also { audit("required") }
            is Permit.Mismatch -> Decision.Mismatch(asked, p.reason, byMode).also { audit("mismatch") }
        }
    }

    
    private fun unresolvedDetail(args: JsonObject, readAgeMs: Long?, freshRead: Boolean): String {
        fun arg(k: String) = args[k]?.let { (it as? JsonPrimitive)?.contentOrNull ?: it.toString() }
        val ref = arg("ref")
        return if (ref != null) {
            val sid = arg("snapshotId")
            "ref=$ref snapshotId=$sid age=${readAgeMs?.let { "${it}ms" } ?: "unknown"}"
        } else "x=${arg("x")},y=${arg("y")} freshRead=$freshRead"
    }

    companion object {
        /** Calls whose result stays on this phone after the task. Files in the workspace are not among them: the task prepares things there. */
        val STAYS = setOf(
            Verb.SetAlarm, Verb.SetTimer, Verb.AddCalendarEvent, Verb.BulkAddCalendarEvents, Verb.PhoneDataWrite, Verb.SettingsSet,
            Verb.SkillSave, Verb.SkillImport, Verb.MiniAppSave, Verb.MemorySave, Verb.MemoryEdit, Verb.ProfileEdit, Verb.ScheduleTask,
            Verb.ImageSave, Verb.AudioSave, Verb.VideoSave,
        )

        fun mayBeIrreversible(tools: ToolDispatcher, tool: String, args: JsonObject): Boolean {
            val target = tools.gateTarget(tool)
            if (!IrreversibleDetector.needsCheck(target, args)) return false
            val aim = tools.interfaces.actionTarget(tools.declared(tool), args)
            val checked = aim.args
            val snap = aim.aimed
            return aim.bySight || IrreversibleDetector.classify(target, checked, snap) != null ||
                IrreversibleDetector.unresolved(target, checked, snap)
        }
    }
}
