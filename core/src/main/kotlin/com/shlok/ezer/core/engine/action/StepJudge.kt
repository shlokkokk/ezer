package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.engine.tool.CallWords
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.textAt
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.Risk as ToolRisk
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject

/** What a step would do, as far as the tool and the screen tell. */
class Judged(
    val risk: Risk,
    /** Null for a step that changes nothing that counts. */
    val hit: Irreversible?,
    val card: ConfirmationRequest,
    val screen: ScreenSnapshot? = null,
    val typing: String? = null,
    val nameless: Boolean = false,
    val unsure: Boolean = false,
    val stays: Boolean = false,
    /** Ezer would work its own app. */
    val ownApp: Boolean = false,
) {
    val stakes: Stakes get() = Stakes(risk, unsure, stays)

    /** Only the mode wants a question here, neither money nor the tool itself. */
    val byMode: Boolean get() = risk.ask == null && !risk.payment

    /** A yes for the whole task needs somebody or something it is for. */
    val taskWide: Boolean get() = !risk.payment && !unsure && !nameless && card.target.isNotBlank() && CardWords.plain(screen)

    val sends: Boolean get() = hit?.action in SENDS || hit != null && card.action in SENDS

    /**
     * Whether [now] is still what the owner saw in this one. For a purchase the amounts have to be the same, other lines there may be a clock.
     * Without a name for the target the whole page has to be the same, because nothing else tells one chat from another.
     */
    fun same(now: Judged): Boolean {
        if (hit?.action != now.hit?.action || hit?.matched != now.hit?.matched || risk != now.risk || now.unsure && !unsure) return false
        if (card.action != now.card.action || card.app != now.card.app || card.target != now.card.target) return false
        if (risk.payment) return money(screen) == money(now.screen)
        return card.content == now.card.content && (card.target.isNotBlank() || page(screen) == page(now.screen))
    }

    private fun page(s: ScreenSnapshot?) = s?.elements?.map { it.name.trim() }
    private fun money(s: ScreenSnapshot?) = s?.elements?.filter { !it.editable }?.map { it.name.trim() }?.filter(MONEY::containsMatchIn)

    private companion object {
        val SENDS = setOf(IrrevAction.send, IrrevAction.submit)
        val MONEY = Regex("[¥$€£₹]|(?i:(?<!\\p{L})(?:rs|inr|usd|eur|gbp|total|dollars?|rupees?)(?!\\p{L}))")
    }
}

/** Finds out what a step would do. What cannot be found out makes it unsure, never harmless. */
class StepJudge(
    private val screens: ScreenDesk,
    private val ownPackage: String?,
    /** Whether the same step was started before and nobody knows how it ended. */
    private val unclear: (Judged) -> Boolean = { false },
) {
    /** [args] have the real codes in them, as the owner should read them. */
    suspend fun judge(tool: EngineTool, args: JsonObject, aim: Aim): Judged {
        val onScreen = !tool.offScreen && (tool.writesScreen || tool.touch != null)
        val now = if (onScreen) screens.now() else null
        val label = tool.label ?: tool.name
        val words = tool.card(args)
        val touched = if (tool.touch != null) touched(tool, args, aim, now) else null
        val own = own(tool, args, words, touched)
        val risk = stricter(own, touched?.risk) ?: Risk(if (tool.risk == ToolRisk.Read) ActionRisk.Read else ActionRisk.Change)
        val ask = risk.ask
        val counts = risk.level.outward || risk.payment || ask != null
        val hit = touched?.hit ?: if (!counts) null else if (ask != null) Irreversible(ask.action, ask.content) else Irreversible(words?.action?.takeIf { tool.touch != null } ?: IrrevAction.other, tool.name)
        val card = ask ?: touched?.let { CardWords.of(it.hit, it.nameless, now ?: aim.read, typing(tool, args)) } ?: words
            ?: ConfirmationRequest(IrrevAction.other, "", CallWords.lines(label, args), null, "ezer:${tool.capability ?: "task"}")
        val first = Judged(risk, hit, card, if (onScreen) now ?: aim.read else null, typing(tool, args), touched?.nameless == true,
            unsure = touched != null && (now == null || CardWords.app(now) == null), stays = stays(tool, args, risk), ownApp = ownApp(tool, args, now))
        return if (hit == null || first.unsure || !unclear(first)) first
        else Judged(risk, hit, card, first.screen, first.typing, first.nameless, unsure = true, first.stays, first.ownApp)
    }

    private class Touched(val hit: Irreversible, val risk: Risk, val nameless: Boolean)

    private fun touched(tool: EngineTool, args: JsonObject, aim: Aim, now: ScreenSnapshot?): Touched? {
        val target = tool.touch
        if (!IrreversibleDetector.needsCheck(target, aim.args)) return null
        val shown = now ?: aim.read
        // Leaving a page is no step that counts. Everything else a page asks is.
        if (args.textAt("action") == "dialog" && shown?.web?.dialog?.kind == PageDialog.BEFORE_UNLOAD) return null
        val named = IrreversibleDetector.classify(target, aim.args, aim.read, now)
        val nameless = named == null && (shown == null || IrreversibleDetector.unresolved(target, aim.args, aim.read, now))
        val hit = named ?: if (nameless) Irreversible(IrrevAction.other, tool.name) else return null
        val pays = when (hit.action) {
            IrrevAction.pay, IrrevAction.order -> true
            IrrevAction.other -> shown != null && IrreversibleDetector.hasPayableAmount(shown)
            else -> false
        }
        return Touched(hit, Risk(levelOf(hit.action), payment = pays), nameless)
    }

    private fun own(tool: EngineTool, args: JsonObject, words: ConfirmationRequest?, touched: Touched?): Risk? {
        val said = tool.judged(args)
        val risk = when {
            // The words name what the button does, and the button itself was looked at too.
            tool.touch != null && words != null && said == null -> if (touched == null) Risk(levelOf(words.action)) else null
            tool.touch == null && tool.risk == ToolRisk.External && said == null && words == null && !tool.composite -> Risk(ActionRisk.External)
            else -> ApprovalTable.declared(said, words != null)
        }
        val spends = (risk?.ask ?: words)?.spends == true
        return if (spends && risk?.payment != true) (risk ?: Risk(ActionRisk.Irreversible)).copy(payment = true) else risk
    }

    private fun levelOf(action: IrrevAction): ActionRisk = when (action) {
        IrrevAction.send, IrrevAction.submit -> ActionRisk.External
        IrrevAction.pay, IrrevAction.order, IrrevAction.delete -> ActionRisk.Irreversible
        IrrevAction.other -> ActionRisk.Unknown
    }

    private fun stricter(a: Risk?, b: Risk?): Risk? {
        if (a == null || b == null) return a ?: b
        return Risk(maxOf(a.level, b.level, compareBy(STRICTNESS::indexOf)), a.payment || b.payment, a.ask ?: b.ask, a.quiet && b.quiet)
    }

    private fun stays(tool: EngineTool, args: JsonObject, risk: Risk): Boolean {
        val leaves = tool.leaves(args)
        val contradicts = leaves == Leaves.Nothing && tool.risk != ToolRisk.Read
        return leaves.stays || contradicts || leaves != Leaves.Screen && risk.level.outward && !risk.quiet
    }

    private fun typing(tool: EngineTool, args: JsonObject): String? = if (tool.verb == Verb.TypeText) args.textAt("text") else null

    private fun ownApp(tool: EngineTool, args: JsonObject, now: ScreenSnapshot?): Boolean {
        val own = ownPackage ?: return false
        return !tool.offScreen && tool.writesScreen && (now?.packageName == own || APP_FIELDS.any { args.textAt(it)?.trim() == own })
    }

    private companion object {
        val STRICTNESS = listOf(ActionRisk.Read, ActionRisk.Change, ActionRisk.External, ActionRisk.Unknown, ActionRisk.Irreversible)
        val APP_FIELDS = listOf("package", "packageName", "app")
    }
}
