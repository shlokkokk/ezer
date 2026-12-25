package com.shlok.ezer.core.safety.gate

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import java.math.BigDecimal
import kotlin.math.abs

/** [people]: one question about messages to several people. [content] then holds the same list as text. */
data class ConfirmationRequest(
    val action: IrrevAction, val target: String, val content: String, val amount: String?, val app: String,
    val people: List<PersonText> = emptyList(),
) {
    val spends: Boolean get() = amount != null || action == IrrevAction.order || action == IrrevAction.pay
}

/** One message of a list: who gets it, by the name of the chat or the number, and its exact text. */
data class PersonText(val to: String, val text: String)

sealed interface DeclareResult {
    
    data object Mismatch : DeclareResult
    
    data object Declined : DeclareResult
    
    data object Unsupported : DeclareResult
    data object Pending : DeclareResult
}

sealed interface Permit {
    data object Allowed : Permit
    
    data object NoGrant : Permit
    
    data class Mismatch(val reason: String) : Permit
}

/** [trust]: whom the owner no longer wants to be asked about. Without it every message is asked about. */
class ConfirmationGate(private val trust: TaskTrust? = null) {
    private var pending: ConfirmationRequest? = null
    private var grant: ConfirmationRequest? = null
    private val declined = mutableSetOf<Pair<IrrevAction, String>>()
    
    private var pendingTaskWide = false
    private var pendingAlone = false
    private val declinedAlone = mutableSetOf<ConfirmationRequest>()
    
    private val taskGrants = mutableSetOf<SameKind>()
    private val listed = mutableSetOf<Pair<String, PersonText>>()

    
    /** [alone]: a no counts for exactly this request. Otherwise it counts for the same action anywhere in the app. */
    @Synchronized fun declare(req: ConfirmationRequest, foregroundApp: String?, taskWide: Boolean = false, alone: Boolean = false): DeclareResult {
        if (req.action == IrrevAction.pay) return DeclareResult.Unsupported
        if (req in declinedAlone || !alone && req.action to req.app in declined) return DeclareResult.Declined
        if (foregroundApp == null || foregroundApp != req.app) return DeclareResult.Mismatch
        pending = req
        pendingTaskWide = taskWide
        pendingAlone = alone
        return DeclareResult.Pending
    }

    
    @Synchronized fun allowsForTask(ask: ConfirmationRequest): Boolean = sameKind(ask) in taskGrants

    
    fun trusts(ask: ConfirmationRequest): Boolean = trust?.covers(ask) == true

    fun decide(approved: Boolean, step: Int = 0) {
        decide(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny, step)
    }

    
    /** Not [answered]: nobody was there to say no. The step stays refused, but it says nothing about the person it was for. */
    @Synchronized fun decide(choice: ConfirmChoice, step: Int, answered: Boolean = true) {
        val req = pending ?: return
        pending = null
        if (answered && pendingAlone && (pendingTaskWide || !choice.approved)) trust?.answered(req, choice.approved)
        if (!choice.approved) {
            if (pendingAlone) declinedAlone += req else declined += req.action to req.app
            return
        }
        if (req.people.isNotEmpty()) {
            listed += req.people.map { req.app to it }
            return
        }
        if (choice == ConfirmChoice.Task && pendingTaskWide) taskGrants += sameKind(req) else grant = req
    }

    /** The owner already chose this number, for exactly this call or message. */
    @Synchronized fun allowExactly(ask: ConfirmationRequest) { grant = ask }

    /** The owner already said yes to exactly this message, in another question. */
    @Synchronized fun allowOnce(message: ConfirmationRequest) { listed += message.app to PersonText(message.target, message.content) }

    
    @Synchronized fun permits(hit: Irreversible, screen: ScreenSnapshot?, step: Int, typing: String? = null, seen: List<String> = emptyList()): Permit {
        val g = grant ?: return Permit.NoGrant
        grant = null
        val r = g
        val reason = when {
            hit.action == IrrevAction.pay -> "payment is never approved here"
            hit.action != r.action -> "approved ${r.action.name} but this step is ${hit.action.name}"
            screen?.packageName == null || screen.packageName != r.app -> "approved in ${r.app} but the screen shows ${screen?.packageName ?: "unknown"}"
            !targetShown(r, screen) && !(textless(screen) && seenShows(r, seen)) -> "the target \"${r.target}\" is not shown " + (if (r.action == IrrevAction.send) "in the title area" else "on the screen")
            r.action == IrrevAction.send && !contentMatches(r.content, screen, typing) && !(textless(screen) && seenShows(r, seen)) -> "the text to send is not exactly what was approved"
            amountBinds(hit, screen) && !amountShown(r.amount, screen, hit.matched) -> "the approved amount ${r.amount ?: "(none)"} is not on the screen"
            else -> return Permit.Allowed
        }
        return Permit.Mismatch(reason)
    }

    
    @Synchronized fun permitsExactly(ask: ConfirmationRequest, step: Int): Permit {
        val g = grant ?: return Permit.NoGrant
        grant = null
        return when {
            g != ask -> Permit.Mismatch("approved a different action than this one")
            else -> Permit.Allowed
        }
    }

    
    private fun textless(s: ScreenSnapshot) = s.elements.none { it.name.isNotBlank() }

    
    private fun seenShows(r: ConfirmationRequest, seen: List<String>): Boolean {
        val t = targetPattern(r.target) ?: return false
        return seen.any { t.containsMatchIn(it) }
    }

    /**
     * Whether a list the owner said yes to has exactly this message, and uses it up. On a [screen] the name has to be the title as a whole:
     * a yes for "Sam" says nothing about "Sam Work". When in doubt the owner is asked about this one.
     */
    @Synchronized fun takeListed(ask: ConfirmationRequest, screen: ScreenSnapshot?): Boolean {
        if (ask.action != IrrevAction.send) return false
        fun words(s: String) = s.trim().replace(SPACES, " ")
        fun named(to: String) = if (screen == null) words(ask.target) == words(to) else screen.elements.any {
            !it.editable && it.bounds.size == 4 && it.bounds[1] <= TITLE_BAND && words(it.name) == words(to)
        }
        val one = listed.firstOrNull { (app, m) -> app == ask.app && words(m.text) == words(ask.content) && named(m.to) } ?: return false
        return listed.remove(one)
    }

    
    val hasGrant: Boolean @Synchronized get() = grant != null

    
    val granted: ConfirmationRequest? @Synchronized get() = grant

    @Synchronized fun reset() {
        pending = null
        grant = null
        declined.clear()
        declinedAlone.clear()
        taskGrants.clear()
        listed.clear()
    }

    
    private fun targetShown(r: ConfirmationRequest, s: ScreenSnapshot): Boolean {
        val t = targetPattern(r.target) ?: return false
        return s.elements.any { e ->
            !e.editable && t.containsMatchIn(e.name) && (r.action != IrrevAction.send || (e.bounds.size == 4 && e.bounds[1] <= TITLE_BAND))
        }
    }

    /**
     * The approved target as whole words, ignoring case and spacing: an approval for "Sam" must not cover "Samantha".
     * Scripts written without spaces have no word edges, so there the target may sit inside a longer run.
     */
    private fun targetPattern(target: String): Regex? {
        val t = norm(target)
        if (t.length < 2) return null
        val kept = t.take(MATCH_CHARS)
        fun spaced(c: Char) = c.isDigit() || (c.isLetter() && Character.UnicodeScript.of(c.code) in SPACED_SCRIPTS)
        val before = if (spaced(kept.first())) "(?<![\\p{L}\\p{N}])" else ""
        val after = if (kept.length == t.length && spaced(kept.last())) "(?![\\p{L}\\p{N}])" else ""
        return Regex(before + kept.map { Regex.escape(it.toString()) }.joinToString("\\s*") + after, RegexOption.IGNORE_CASE)
    }

    
    private fun contentMatches(content: String, s: ScreenSnapshot, typing: String?): Boolean {
        val capped = content.endsWith("…")
        val c = norm(content.removeSuffix("…"))
        fun same(x: String) = norm(x).let { if (capped) it.startsWith(c) else it == c }
        if (typing != null) return same(typing)
        return s.elements.any { it.editable && !it.hint && same(it.name) }
    }

    
    private fun amountBinds(hit: Irreversible, s: ScreenSnapshot): Boolean = when (hit.action) {
        IrrevAction.order, IrrevAction.pay, IrrevAction.other -> true
        IrrevAction.send -> false
        IrrevAction.submit, IrrevAction.delete -> IrreversibleDetector.hasPayableAmount(s)
    }

    
    private fun amountShown(amount: String?, s: ScreenSnapshot, button: String): Boolean {
        val declared = amount?.let { currencyFree(it) }?.let { NUMBER.find(it)?.value }?.toBigDecimalOrNull() ?: return false
        val currency = MoneyText.currency(amount)
        // A yes for ₹500 is none for $500. An amount without a currency was not about one.
        fun same(x: Amount) = x.value.compareTo(declared) == 0 && (currency == null || x.currency == null || currency == x.currency)
        val shown = s.elements.filter { !it.editable && !it.hint }
        val scrollables = s.elements.filter { it.scrollable }
        fun outside(e: UiElement) = scrollables.none { inside(e, it) }
        val labels = shown.filter { e -> TOTAL_LABEL.containsMatchIn(e.name) }
        if (labels.isNotEmpty()) {
            val totals = labels.map { it to totalOf(it, shown) }
            if (totals.any { it.second == null }) return false
            val out = totals.filter { outside(it.first) }
            if (out.isNotEmpty()) return out.all { same(it.second!!) }
            val b = shown.firstOrNull { it.name.trim() == button }
            val near = totals.minByOrNull { (e, _) -> if (b == null) -top(e) else abs(centerY(e) - centerY(b)) }!!
            return same(near.second!!)
        }
        val largest = shown.filter(::outside).flatMap { amounts(it.name) }.maxByOrNull { it.value } ?: return false
        return same(largest)
    }

    
    private fun totalOf(label: UiElement, shown: List<UiElement>): Amount? {
        fun after(text: String) = TOTAL_LABEL.findAll(text).map { text.substring(it.range.last + 1) }
            .firstNotNullOfOrNull { amounts(it).firstOrNull() }
        return after(label.name) ?: after(IrreversibleDetector.rowText(label, shown))
    }

    private fun currencyFree(t: String) = MoneyText.withoutGrouping(t)

    
    private class Amount(val value: BigDecimal, val currency: String?)

    private fun amounts(name: String): List<Amount> {
        val t = currencyFree(name)
        return CURRENCY.findAll(t).filter { m ->
            val before = t.substring(maxOf(0, m.range.first - DISCOUNT_WINDOW), m.range.first)
            !DISCOUNTS.containsMatchIn(before) && !DISCOUNT_AFTER.containsMatchIn(t.substring(m.range.last + 1)) && !before.trimEnd().endsWith("-")
        }.mapNotNull { m -> m.groupValues[1].ifEmpty { m.groupValues[2] }.toBigDecimalOrNull()?.let { Amount(it, MoneyText.currency(m.value)) } }.toList()
    }

    private fun top(e: UiElement) = if (e.bounds.size == 4) e.bounds[1] else 0
    private fun centerY(e: UiElement) = if (e.bounds.size == 4) (e.bounds[1] + e.bounds[3]) / 2 else 0

    private fun inside(c: UiElement, p: UiElement): Boolean {
        val a = c.bounds; val b = p.bounds
        return a.size == 4 && b.size == 4 && a[0] >= b[0] && a[1] >= b[1] && a[2] <= b[2] && a[3] <= b[3]
    }

    private fun norm(s: String) = s.filterNot { it.isWhitespace() }.lowercase()

    
    data class SameKind(val action: IrrevAction, val app: String, val target: String)

    companion object {
        fun sameKind(r: ConfirmationRequest) = SameKind(r.action, r.app, r.target.trim())

        const val MATCH_CHARS = 60
        private val SPACES = Regex("\\s+")
        private val SPACED_SCRIPTS = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK)
        
        const val TITLE_BAND = 150
        private val NUMBER = Regex("\\d+(\\.\\d+)?")
        private val CURRENCY = Regex(MoneyText.BEFORE + "\\s*(\\d+(?:\\.\\d+)?)|(\\d+(?:\\.\\d+)?)\\s*(?i:USD|EUR|GBP|INR|dollars?|rupees?)")
        private val TOTAL_LABEL = IrreversibleDetector.TOTAL_LABEL
        private val DISCOUNTS = Regex("(?<!\\p{L})(?:discount|off|coupon|promo|shipping|delivery|save|saved|savings|voucher)(?!\\p{L})", RegexOption.IGNORE_CASE)
        /** English names the discount after the number: "$150 off", "$5 coupon". */
        private val DISCOUNT_AFTER = Regex("^\\s*(?:off|discount|coupon|voucher|cashback)(?!\\p{L})", RegexOption.IGNORE_CASE)
        private const val DISCOUNT_WINDOW = 14
    }
}
