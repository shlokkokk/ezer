package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Approval
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.engine.model.ModelJson.field
import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector
import com.shlok.ezer.core.engine.screen.session.interfaces
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.web.number
import com.shlok.ezer.core.person.Outside
import com.shlok.ezer.core.person.OutsideGuard
import com.shlok.ezer.core.person.PersonGuard
import com.shlok.ezer.core.person.PersonVerdict
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.Permit
import com.shlok.ezer.core.safety.gate.contains
import com.shlok.ezer.core.screen.observation.Look
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.Recipient
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.writesScreen
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What is decided about one step. */
sealed interface Decision {
    data object Clear : Decision

    /** Let through, though nobody can say what is at that spot. */
    data class Traced(val detail: String) : Decision
    data object Unresolved : Decision

    /** The owner has to say yes. [byMode]: only because they want to be asked first. [taskWide]: one answer may stand for the whole task. */
    data class Required(val hit: Irreversible, val ask: ConfirmationRequest? = null, val taskWide: Boolean = false, val byMode: Boolean = false) : Decision

    /** There was a yes, but to something else. */
    data class Mismatch(val hit: Irreversible, val reason: String, val byMode: Boolean = false) : Decision
    data class Denied(val hit: Irreversible, val byMode: Boolean = false) : Decision

    /** Only noted: [would] is what the step would have done. */
    data class Preview(val hit: Irreversible, val would: ConfirmationRequest) : Decision
    data object OwnApp : Decision

    /** It is not certain that this goes to the person the user means. */
    data class WrongPerson(val hit: Irreversible, val verdict: PersonVerdict) : Decision

    /** It would go somewhere only a text spoke of, not the user. */
    data class OutsideTarget(val hit: Irreversible, val outside: Outside) : Decision
}

/**
 * Whether a step may be done, looked at from all sides: what the button or the tool does, who started the task, how often the owner wants to be
 * asked, who it goes to, and whether anybody but a text named that place. Everything is read again each time, also right after the owner said yes.
 */
class ConfirmDecision internal constructor(
    private val tools: ToolDispatcher,
    private val cards: ConfirmationGate?,
    private val approvals: ApprovalSettings = ApprovalSettings.BALANCED,
    private val recorder: ActionRecorder? = null,
    private val run: RunProvenance = RunProvenance(),
    private val ownPackage: String? = null,
) {
    /** [place]: where a button sends something to, for the gap between two sends. [still]: whether the same would go out if it was done now. */
    internal class Judged(val decision: Decision, val place: String? = null, val still: suspend () -> Boolean = { true })

    suspend fun judge(tool: String, args: JsonObject, origin: Origin): Decision = look(tool, args, origin).decision

    internal suspend fun look(tool: String, args: JsonObject, origin: Origin): Judged = Look(tool, args, CallerRules.of(origin), origin).decide()

    /** One look at one step. */
    private inner class Look(private val tool: String, private val given: JsonObject, private val rules: CallerRules, private val origin: Origin) {
        private val verb = tools.verb(tool)
        private val aim = tools.interfaces.actionTarget(tools.declared(tool), given)

        /** With spots that were found by eye turned into places. */
        private val args = aim.args
        private val mode = ApprovalPolicy.modeOf(approvals.mode(), run)

        /** Also in a preview, which shows what asking first would show. */
        private val asksFirst = run.ownerTask && mode <= ApprovalMode.Ask

        /** The words for the card, of a tool that has no button. */
        private val words = if (asksFirst) tools.askFirst(tool, args) else null

        /** No card was shown, because the owner trusts Ezer with this person or said yes for the whole task. */
        private var trusted = false

        suspend fun decide(): Judged {
            if (ownApp(aim.aimed)) return Judged(Decision.OwnApp)
            outside(Irreversible(IrrevAction.other, tool)) { it.link(args, rules.asks) }?.let { return Judged(it) }
            if (mode == ApprovalMode.Preview) keptByPreview()?.let { return Judged(it) }
            val own = tools.approvalRisk(tool, args)
            val to = tools.recipient(tool, args)
            if (to != null) person(Irreversible(IrrevAction.send, to.number)) { guard ->
                guard.check(to.number, to.app, to.text, rules.asks).also { if (it.coversText()) (words ?: own?.ask)?.let { ask -> cards?.allowExactly(ask) } }
            }?.let { return Judged(it) }
            val declared = ApprovalPolicy.declared(own, words)
            return if (declared != null) Judged(byItself(declared, to)) else byButton()
        }

        /** A tool that says by itself how far it reaches. */
        private suspend fun byItself(risk: Risk, to: Recipient?): Decision {
            permission(null, risk, null, null) { words ?: AskWords.ofTool(tools.label(tool) ?: tool, tool, args) }?.let { return it }
            // A card has shown where it goes. Without one, the user has to have named it.
            val shown = !trusted && (asksFirst || ApprovalPolicy.decide(risk, run, mode) == Approval.Ask)
            if (shown || risk.quiet || !risk.level.outward) return Decision.Clear
            return outside(Irreversible(IrrevAction.send, to?.number ?: tool)) { it.tool(to?.number, args, to?.text.orEmpty(), rules.asks) } ?: Decision.Clear
        }

        /** A step on a screen, judged by the button it hits. */
        private suspend fun byButton(): Judged {
            val target = tools.gateTarget(tool)
            val matters = cards != null || rules.alwaysJudges || asksFirst
            if (!matters || !IrreversibleDetector.needsCheck(target, given)) return Judged(Decision.Clear)
            val before = aim.aimed
            val now = aim.now()
            if (ownApp(now)) return Judged(Decision.OwnApp)
            val screen = now ?: before
            val hit = IrreversibleDetector.classify(target, args, before, now)
            val typing = if (verb == Verb.TypeText) scalar(given, "text") else null
            val sends = hit?.action == IrrevAction.send || hit?.action == IrrevAction.submit
            val place = if (sends) OutwardPacing.siteOf(screen?.packageName, screen?.web != null) else null

            suspend fun decided(): Decision {
                if (hit?.action == IrrevAction.send && screen != null) toRightPerson(hit, screen, typing)?.let { return it }
                permission(hit, ButtonRisk.of(verb, hit, screen), screen, typing) { AskWords.ofScreen(it, screen, typing) }?.let { return it }
                if (sends && screen != null && (!asksFirst || trusted)) toKnownPlace(hit!!, screen, typing)?.let { return it }
                if (hit != null || !IrreversibleDetector.unresolved(target, args, before, now)) return Decision.Clear
                if (rules.namedSpotsOnly) return Decision.Unresolved
                if (asksFirst) permission(null, Risk(ActionRisk.Unknown), screen, typing) { AskWords.ofUnknownSpot(screen) }?.let { return it }
                return Decision.Traced(spot(seenNow = now != null))
            }
            return Judged(decided(), place) {
                val later = if (hit == null || screen == null) null else aim.now()
                later == null || later.packageName == screen!!.packageName && AskWords.ofScreen(hit!!, later, typing) == AskWords.ofScreen(hit, screen, typing)
            }
        }

        private suspend fun toRightPerson(hit: Irreversible, screen: ScreenSnapshot, typing: String?): Decision? = person(hit) { guard ->
            val text = AskWords.written(screen, typing)
            val first = guard.check(screen, text, rules.asks)
            // The user may have taken minutes to answer: another chat can be open by now.
            val last = if (first is PersonVerdict.Go && first.chose) aim.now()?.let { guard.check(it, text, mayAsk = false) } ?: first else first
            if (asksFirst && first.coversText() && last is PersonVerdict.Go) cards?.allowOnce(AskWords.ofScreen(hit, screen, typing))
            last
        }

        /** No card has shown where it goes, so the user has to have named the place. The question about that takes time as well. */
        private suspend fun toKnownPlace(hit: Irreversible, screen: ScreenSnapshot, typing: String?): Decision? = outside(hit) { guard ->
            val text = AskWords.written(screen, typing)
            guard.screen(screen, text, rules.asks, message = hit.action == IrrevAction.send)
                ?: aim.now()?.takeIf { AskWords.written(it, typing) != text }?.let { Outside(AskWords.title(it.elements).orEmpty(), answered = false) }
        }

        /** Null when it may be done. [ask] makes the words of the card. */
        private fun permission(
            hit: Irreversible?, risk: Risk, screen: ScreenSnapshot?, typing: String?, ask: (Irreversible) -> ConfirmationRequest,
        ): Decision? {
            val what = hit ?: risk.ask?.let { Irreversible(it.action, it.content) }
                ?: Irreversible(IrrevAction.other, screen?.let { ButtonRisk.target(verb, args, it) }?.name?.trim()?.ifEmpty { null } ?: tool)
            fun noted(decision: String, result: Decision?): Decision? {
                if (result != null || risk.level.outward || risk.payment) recorder?.approval(origin, tool, what, risk, decision)
                return result
            }

            val byMode = run.ownerTask && mode == ApprovalMode.Ask && risk.ask == null && !risk.payment
            when (ApprovalPolicy.decide(risk, run, mode)) {
                Approval.Allow -> return noted(ALLOWED, null)
                Approval.Deny -> return noted("denied", Decision.Denied(what, byMode))
                Approval.Preview -> return Decision.Preview(what, risk.ask ?: ask(what))
                Approval.Ask -> Unit
            }
            val card = if (byMode) ask(what) else risk.ask
            val taskWide = if (byMode) AskWords.standsForTask(card!!, screen) else risk.taskWide
            val open = Decision.Required(what, card, taskWide, byMode)
            val gate = cards?.takeIf { rules.asks } ?: return noted("required", open)
            if (card != null && taskWide && (gate.allowsForTask(card) || byMode && gate.trusts(card))) {
                trusted = byMode
                return noted(ALLOWED, null)
            }
            if (byMode && AskWords.oneField(screen) && gate.takeListed(card!!, screen)) return noted(ALLOWED, null)
            // The model may have asked by itself before. That yes is held against the screen, a yes on this card only against the card.
            val onCard = card != null && (!byMode || hit == null || gate.granted == card)
            val permit = if (onCard) gate.permitsExactly(card!!, origin.step) else gate.permits(what, screen, origin.step, typing, listOfNotNull(aim.seen))
            return when (permit) {
                Permit.Allowed -> noted(ALLOWED, null)
                Permit.NoGrant -> noted("required", open)
                is Permit.Mismatch -> noted("mismatch", Decision.Mismatch(what, permit.reason, byMode))
            }
        }

        /** A step whose traces would stay. Asking the user about a purchase leads to one, so it ends here too. */
        private fun keptByPreview(): Decision.Preview? {
            if (verb == Verb.ScheduleTask && text("op") == "list") return null
            val paysByHand = verb == Verb.HandToUser && text("reason") == "payment"
            val asksForYes = verb == Verb.RequestConfirmation
            val action = when {
                paysByHand -> IrrevAction.pay
                asksForYes -> IrrevAction.entries.find { it.name == text("action") } ?: IrrevAction.other
                verb in STAYS -> return Decision.Preview(Irreversible(IrrevAction.other, tool), AskWords.ofTool(tools.label(tool) ?: tool, tool, args))
                else -> return null
            }
            fun field(name: String) = text(name).orEmpty()
            return Decision.Preview(Irreversible(action, tool), ConfirmationRequest(action, field("target"), field("content").ifEmpty { field("item") }, text("amount")?.ifEmpty { null }, field("app")))
        }

        private suspend fun person(hit: Irreversible, check: suspend (PersonGuard) -> PersonVerdict): Decision? {
            val verdict = tools.persons?.takeIf { run.ownerTask }?.let { check(it) } ?: return null
            return if (verdict is PersonVerdict.Go) null else Decision.WrongPerson(hit, verdict)
        }

        private suspend fun outside(hit: Irreversible, check: suspend (OutsideGuard) -> Outside?): Decision? =
            tools.outside?.takeIf { run.ownerTask }?.let { check(it) }?.let { Decision.OutsideTarget(hit, it) }

        /** The question about the person showed the whole text, so its answer is also the yes. For a plan the user may have given it beforehand. */
        private fun PersonVerdict.coversText() = this is PersonVerdict.Go && (chose || planned && tools.sendsAllowed)

        private fun ownApp(screen: ScreenSnapshot?): Boolean {
            val own = ownPackage?.takeIf { tools.writesScreen(tool) } ?: return false
            return screen?.packageName == own || listOf("package", "uri").any { key -> scalar(given, key)?.contains(own) == true }
        }

        private fun text(key: String): String? = scalar(args, key)

        private fun spot(seenNow: Boolean): String {
            fun shown(key: String) = given[key]?.let { (it as? JsonPrimitive)?.contentOrNull ?: it.toString() }
            val ref = shown("ref") ?: return "x=${shown("x")},y=${shown("y")} freshRead=$seenNow"
            return "ref=$ref snapshotId=${shown("snapshotId")} age=${aim.readAgeMs?.let { "${it}ms" } ?: "unknown"}"
        }
    }

    companion object {
        private const val ALLOWED = "allowed"

        private fun scalar(args: JsonObject, key: String): String? = (args[key] as? JsonPrimitive)?.contentOrNull

        /** Calls whose result stays on this phone after the task. Files in the workspace are not among them: the task prepares things there. */
        val STAYS = setOf(
            Verb.SetAlarm, Verb.SetTimer, Verb.AddCalendarEvent, Verb.BulkAddCalendarEvents, Verb.PhoneDataWrite, Verb.SettingsSet,
            Verb.SkillSave, Verb.SkillImport, Verb.MiniAppSave, Verb.MiniAppRun, Verb.MiniAppUndo, Verb.MemorySave, Verb.MemoryEdit, Verb.ProfileEdit,
            Verb.ScheduleTask, Verb.ImageSave, Verb.AudioSave, Verb.VideoSave, Verb.UpdateDeviceDirectoryDescription, Verb.SelfFavorites,
        )

        /** Without another look at the screen. A spot found by eye always counts as one that may be. */
        fun mayBeIrreversible(tools: ToolDispatcher, tool: String, args: JsonObject): Boolean {
            val target = tools.gateTarget(tool)
            if (!IrreversibleDetector.needsCheck(target, args)) return false
            val aim = tools.interfaces.actionTarget(tools.declared(tool), args)
            return aim.bySight || IrreversibleDetector.classify(target, aim.args, aim.aimed) != null || IrreversibleDetector.unresolved(target, aim.args, aim.aimed)
        }
    }
}
