package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.Approval
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.action.FollowUp
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.error
import com.shlok.ezer.core.engine.tool.worked
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.Permit
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.safety.guard.GuardVerdict
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One step on its way through the checks. [call] is what runs, with stand-ins for codes; [args] have the real ones, for the decision.
 * [note] goes into the answer when the target was not found by its exact words.
 */
internal class Step(
    val call: Part.ToolCall, val tool: EngineTool, val args: JsonObject, val aim: Aim, val rules: CallerRules, val number: Int, val followUp: FollowUp,
    val before: List<GuardVerdict>, val note: JsonObject? = null,
)

internal sealed interface Verdict {
    /** [agreed]: the owner said yes to exactly this step, now or earlier. */
    class Go(val judged: Judged, val agreed: Boolean) : Verdict
    class No(val outcome: StepOutcome) : Verdict
}

/**
 * Decides about one step and asks the owner when it has to. After every question all of it is decided again from the start: minutes may have
 * gone by, and the step is only made when it is still the one the owner saw.
 */
internal class Consent(
    private val judge: StepJudge, private val gate: ConfirmationGate?, private val approvals: ApprovalSettings, private val run: RunProvenance,
    private val people: RecipientCheck, private val screens: ScreenDesk, private val log: StepLog, private val secrets: SecretText,
    private val stopped: () -> Boolean,
) {
    /** How the owner's yes was found, if there is one. */
    private enum class Yes { None, Card, Earlier, Standing }

    suspend fun decide(step: Step): Verdict {
        var judged = judge.judge(step.tool, step.args, step.aim)
        if (judged.nameless) log.note("gate_unresolved", "${step.tool.name} freshRead=${judged.screen != null}")
        val approval = ApprovalTable.decide(judged.stakes, run, approvals.mode())
        against(step, judged, approval)?.let { return Verdict.No(it) }
        if (judged.nameless && step.rules.namedSpotsOnly) return Verdict.No(refused(step, null, "target_unresolved", StepWords.nameless(), null, judged))

        val sends = run.ownerTask && (judged.sends || step.tool.destination(step.args) != null)
        // A tool that works no screen may have an address in any of its fields.
        val reaches = sends || run.ownerTask && step.tool.touch == null && judged.hit != null && judged.risk.level.outward && !judged.risk.quiet
        var yes = Yes.None
        if (run.ownerTask) when (val r = checked("outside_target") { people.link(step.args, step.rules.showsCards) }) {
            is Recipient.Refused -> return Verdict.No(refused(step, "denied", r.code, r.content, judged))
            Recipient.Fine, Recipient.Agreed -> Unit
            Recipient.Chosen -> judged = when (val again = again(step, judged, agreed = true)) { is Verdict.Go -> again.judged; is Verdict.No -> return again }
        }
        if (sends) when (val r = person(step, judged)) {
            Recipient.Fine -> Unit
            Recipient.Chosen -> {
                judged = when (val again = again(step, judged, agreed = true)) { is Verdict.Go -> again.judged; is Verdict.No -> return again }
                yes = Yes.Card
            }
            Recipient.Agreed -> yes = Yes.Standing
            is Recipient.Refused -> return Verdict.No(refused(step, "denied", r.code, r.content, judged))
        }
        if (approval == Approval.Ask && (yes == Yes.None || judged.risk.payment || judged.unsure)) {
            when (val asked = permission(step, judged)) {
                is Permission.Refused -> return Verdict.No(asked.outcome)
                is Permission.Given -> { yes = asked.yes; judged = asked.judged }
            }
        }
        // A yes on a card was a yes to this address and this text. In all other cases nobody has seen yet where it goes.
        if (reaches && (yes == Yes.None || yes == Yes.Standing)) when (val r = place(step, judged)) {
            Recipient.Fine, Recipient.Agreed -> Unit
            Recipient.Chosen -> judged = when (val again = again(step, judged, agreed = true)) { is Verdict.Go -> again.judged; is Verdict.No -> return again }
            is Recipient.Refused -> return Verdict.No(refused(step, "denied", r.code, r.content, judged))
        }
        if (judged.hit != null) log.decided(step.number, step.rules.source, step.tool.name, judged, "allowed")
        return Verdict.Go(judged, agreed = yes != Yes.None)
    }

    /** The whole decision once more, after something took time. A step that is not the same any more is not made. */
    suspend fun again(step: Step, seen: Judged, agreed: Boolean): Verdict {
        if (stopped()) return Verdict.No(StepOutcome.Cancelled(step.before))
        try { screens.access(step.tool, step.args, after = false) } catch (e: AppAccessDenied) {
            return Verdict.No(StepOutcome.Refused(e.code, StepWords.blockedApp(e, Happened.No), step.before).also { step.followUp.refused(it.content) })
        }
        val now = judge.judge(step.tool, step.args, step.aim)
        val approval = ApprovalTable.decide(now.stakes, run, approvals.mode())
        against(step, now, approval)?.let { return Verdict.No(it) }
        if (!seen.same(now) || approval == Approval.Ask && !agreed)
            return Verdict.No(refused(step, "mismatch", StepWords.MISMATCH, StepWords.changed(now.hit), now))
        return Verdict.Go(now, agreed)
    }

    /** What no yes can change. */
    private fun against(step: Step, judged: Judged, approval: Approval): StepOutcome.Refused? = when {
        judged.ownApp -> StepOutcome.Refused("own_app", StepWords.ownApp(), step.before).also { step.followUp.refused(it.content) }
        approval == Approval.Preview -> {
            log.card(judged.card, "previewed", step.tool.name)
            refused(step, null, "preview_only", StepWords.preview(), judged)
        }
        approval == Approval.Deny -> {
            val money = judged.risk.payment || !run.ownerTask
            refused(step, "denied", "approval_unavailable", StepWords.unavailable(judged.hit, money), judged)
        }
        else -> null
    }

    private sealed interface Permission {
        class Given(val yes: Yes, val judged: Judged) : Permission
        class Refused(val outcome: StepOutcome) : Permission
    }

    private suspend fun permission(step: Step, judged: Judged): Permission {
        val hit = judged.hit
        fun no(decision: String, code: String, content: JsonObject) = Permission.Refused(refused(step, decision, code, content, judged))
        if (hit?.action == IrrevAction.pay) return no("required", StepWords.REQUIRED, StepWords.spends(hit))
        if (!step.rules.showsCards) return no("required", StepWords.REQUIRED, StepWords.askAlone(hit, byMode = judged.byMode))
        val gate = gate ?: return no("denied", "approval_unavailable", StepWords.unavailable(hit, judged.risk.payment))

        if (!judged.unsure && !judged.risk.payment) {
            if (judged.taskWide && gate.allowsForTask(judged.card)) return Permission.Given(Yes.Standing, judged)
            if (judged.byMode && judged.sends) {
                if (CardWords.plain(judged.screen) && gate.takeListed(judged.card, judged.screen)) return Permission.Given(Yes.Earlier, judged)
                if (judged.taskWide && gate.trusts(judged.card)) return Permission.Given(Yes.Standing, judged)
            }
        }
        // The model asked for this one before. That yes is held against the screen, and used up by looking.
        val permit = when {
            !gate.hasGrant -> Permit.NoGrant
            judged.screen == null || hit == null -> gate.permitsExactly(judged.card, step.number)
            else -> gate.permits(hit, judged.screen, step.number, judged.typing, screens.seenByEye())
        }
        when {
            permit is Permit.Allowed -> return Permission.Given(Yes.Earlier, judged)
            judged.risk.payment -> return if (permit is Permit.Mismatch) no("mismatch", StepWords.MISMATCH, StepWords.otherThanApproved(hit, permit.reason))
                else no("required", StepWords.REQUIRED, StepWords.spends(hit))
            permit is Permit.Mismatch -> return no("mismatch", StepWords.MISMATCH, StepWords.changed(hit))
        }
        return ask(step, judged, gate)
    }

    private suspend fun ask(step: Step, judged: Judged, gate: ConfirmationGate): Permission {
        log.decided(step.number, step.rules.source, step.tool.name, judged, "required")
        val answer = step.followUp.approve(judged.card, judged.taskWide, judged.byMode)
        if (answer == null || !answer.worked) {
            if (stopped()) return Permission.Refused(StepOutcome.Cancelled(step.before))
            val code = answer?.let { it.error ?: StepWords.DECLINED } ?: "approval_unavailable"
            return Permission.Refused(refused(step, "declined", code, answer?.content ?: StepWords.unavailable(judged.hit, money = false), judged))
        }
        val now = when (val again = again(step, judged, agreed = true)) {
            is Verdict.Go -> again.judged
            is Verdict.No -> {
                gate.permitsExactly(judged.card, step.number)
                return Permission.Refused(again.outcome)
            }
        }
        // The yes has to be there, and it is used up here, whether the step works or not.
        val given = now.taskWide && gate.allowsForTask(now.card) || gate.permitsExactly(judged.card, step.number) is Permit.Allowed
        return if (given) Permission.Given(Yes.Card, now) else Permission.Refused(refused(step, "mismatch", StepWords.MISMATCH, StepWords.changed(now.hit), now))
    }

    private suspend fun person(step: Step, judged: Judged): Recipient = checked("person_unclear") { people.person(sending(step, judged)) }
    private suspend fun place(step: Step, judged: Judged): Recipient = checked("outside_target") { people.place(sending(step, judged)) }

    private fun sending(step: Step, j: Judged) =
        Sending(step.tool, step.args, j.hit, step.tool.destination(step.args), j.screen, j.card, run, canAsk = step.rules.showsCards, typing = j.typing)

    /** A check that breaks down has not found the person, so the message does not go out. */
    private suspend fun checked(code: String, check: suspend () -> Recipient): Recipient = try { check() } catch (e: CancellationException) { throw e } catch (e: Exception) {
        Recipient.Refused(code, StepWords.unavailable(null, money = false).let { JsonObject(it + ("error" to JsonPrimitive(code))) })
    }

    private fun refused(step: Step, decision: String?, code: String, content: JsonObject, judged: Judged): StepOutcome.Refused =
        refused(step, decision, code, content, judged.hit ?: Irreversible(judged.card.action, step.tool.name), judged)

    private fun refused(
        step: Step, decision: String?, code: String, content: JsonObject, hit: Irreversible?, judged: Judged,
    ): StepOutcome.Refused {
        if (decision != null) {
            log.decided(step.number, step.rules.source, step.tool.name, judged, decision)
            judged.hit?.let { log.card(it.action, it.matched, null, null, decision) }
        }
        // The model knows a code only by its stand-in, also when the button or the text it meant holds the real one.
        val shown = secrets.hide(content) as JsonObject
        step.followUp.refused(shown)
        return StepOutcome.Refused(code, shown, step.before, hit?.let { it.copy(matched = secrets.hide(it.matched)) })
    }
}
