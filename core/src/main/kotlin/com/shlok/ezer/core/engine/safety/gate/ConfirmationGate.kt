package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.DeclareResult
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.Permit
import com.shlok.ezer.core.safety.gate.PersonText
import com.shlok.ezer.core.safety.gate.TaskTrust
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot

/**
 * What the owner said yes and no to in one task. A yes is good for one try, whether it succeeds or not.
 * [trust]: whom the owner no longer wants to be asked about. Without it every message is asked about.
 */
class ConfirmationGate(private val trust: TaskTrust? = null) {
    /** The question on the screen. [alone]: a no is for exactly this request, else for the same action anywhere in the app. */
    private class Question(val about: ConfirmationRequest, val taskWide: Boolean, val alone: Boolean)

    private data class Kind(val action: IrrevAction, val app: String, val target: String)

    private var question: Question? = null
    private var yes: ConfirmationRequest? = null
    private val refused = HashSet<ConfirmationRequest>()
    private val refusedInApp = HashSet<Pair<IrrevAction, String>>()
    private val wholeTask = HashSet<Kind>()
    private val messages = LinkedHashSet<Pair<String, PersonText>>()

    val hasGrant: Boolean @Synchronized get() = yes != null
    val granted: ConfirmationRequest? @Synchronized get() = yes

    @Synchronized fun declare(req: ConfirmationRequest, foregroundApp: String?, taskWide: Boolean = false, alone: Boolean = false): DeclareResult = when {
        req.action == IrrevAction.pay -> DeclareResult.Unsupported
        req in refused || !alone && req.action to req.app in refusedInApp -> DeclareResult.Declined
        foregroundApp != req.app -> DeclareResult.Mismatch
        else -> DeclareResult.Pending.also { question = Question(req, taskWide, alone) }
    }

    fun decide(approved: Boolean, step: Int = 0) = decide(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny, step)

    /** Not [answered]: nobody was there to say no. The step stays refused, but it says nothing about the person it was for. */
    @Synchronized fun decide(choice: ConfirmChoice, step: Int, answered: Boolean = true) {
        val q = question ?: return
        question = null
        val req = q.about
        if (answered && q.alone && (q.taskWide || !choice.approved)) trust?.answered(req, choice.approved)
        when {
            !choice.approved -> if (q.alone) refused += req else refusedInApp += req.action to req.app
            req.people.isNotEmpty() -> req.people.mapTo(messages) { req.app to it }
            choice == ConfirmChoice.Task && q.taskWide -> wholeTask += kind(req)
            else -> yes = req
        }
    }

    @Synchronized fun allowsForTask(ask: ConfirmationRequest): Boolean = kind(ask) in wholeTask

    fun trusts(ask: ConfirmationRequest): Boolean = trust?.covers(ask) == true

    /** The owner already chose this number, for exactly this call or message. */
    @Synchronized fun allowExactly(ask: ConfirmationRequest) { yes = ask }

    /** The owner already said yes to exactly this message, in another question. */
    @Synchronized fun allowOnce(message: ConfirmationRequest) { messages += message.app to PersonText(message.target, message.content) }

    @Synchronized fun permits(hit: Irreversible, screen: ScreenSnapshot?, step: Int, typing: String? = null, seen: List<String> = emptyList()): Permit =
        spend { ApprovalCheck.objection(it, hit, screen, typing, seen) }

    @Synchronized fun permitsExactly(ask: ConfirmationRequest, step: Int): Permit = spend { if (it == ask) null else "approved a different action than this one" }

    /** Whether a list the owner said yes to has exactly this message, and uses it up. When in doubt the owner is asked about this one. */
    @Synchronized fun takeListed(ask: ConfirmationRequest, screen: ScreenSnapshot?): Boolean {
        if (ask.action != IrrevAction.send) return false
        val one = messages.firstOrNull { (app, m) ->
            app == ask.app && if (screen == null) ApprovalCheck.same(m, ask.target, ask.content) else ApprovalCheck.sameText(m, ask.content) && ApprovalCheck.titled(m.to, screen)
        }
        return one != null && messages.remove(one)
    }

    @Synchronized fun reset() {
        question = null
        yes = null
        listOf(refused, refusedInApp, wholeTask, messages).forEach { it.clear() }
    }

    private inline fun spend(objection: (ConfirmationRequest) -> String?): Permit {
        val held = yes ?: return Permit.NoGrant
        yes = null
        return objection(held)?.let { Permit.Mismatch(it) } ?: Permit.Allowed
    }

    private fun kind(r: ConfirmationRequest) = Kind(r.action, r.app, r.target.trim())

    companion object {
        const val TITLE_BAND = 150
    }
}
