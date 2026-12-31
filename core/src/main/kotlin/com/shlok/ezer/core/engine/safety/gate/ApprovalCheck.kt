package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.PersonText
import com.shlok.ezer.core.safety.gate.inside
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlin.math.abs

/** Whether the screen right before a step still shows what the owner said yes to. */
internal object ApprovalCheck {
    /** Down to here a chat shows whom it is with. */
    private const val TITLE_BAND = ConfirmationGate.TITLE_BAND
    private const val MATCH_CHARS = 60
    private const val DISCOUNT_WINDOW = 14
    private const val CUT = "…"
    private val SPACES = Regex("\\s+")
    private val SPACED_SCRIPTS = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK)
    private val DISCOUNT_BEFORE = Regex("(?<!\\p{L})(?:discount|off|coupon|promo|shipping|delivery|save|saved|savings|voucher)(?!\\p{L})|-\\s*$", RegexOption.IGNORE_CASE)
    /** "$150 off", "$5 coupon". */
    private val DISCOUNT_AFTER = Regex("^\\s*(?:off|discount|coupon|voucher|cashback)(?!\\p{L})", RegexOption.IGNORE_CASE)

    /** What speaks against taking the step, in words for the model, or null. [typing] is the text the step itself types, [seen] what a picture shows. */
    fun objection(yes: ConfirmationRequest, hit: Irreversible, screen: ScreenSnapshot?, typing: String?, seen: List<String>): String? {
        if (hit.action == IrrevAction.pay) return "payment is never approved here"
        if (hit.action != yes.action) return "approved ${yes.action.name} but this step is ${hit.action.name}"
        val app = screen?.packageName
        if (app == null || app != yes.app) return "approved in ${yes.app} but the screen shows ${app ?: "unknown"}"

        val sends = yes.action == IrrevAction.send
        val name = pattern(yes.target)
        // A screen without a single word can only be judged by its picture.
        val pictured = screen.elements.all { it.name.isBlank() } && name != null && seen.any(name::containsMatchIn)
        if (!pictured) {
            val shown = name != null && screen.elements.any { !it.editable && name.containsMatchIn(it.name) && (!sends || inTitle(it)) }
            if (!shown) return "the target \"${yes.target}\" is not shown " + if (sends) "in the title area" else "on the screen"
            if (sends && !holds(yes.content, screen, typing)) return "the text to send is not exactly what was approved"
        }
        if (asksForAmount(hit.action, screen) && !Prices(screen, hit.matched).show(yes.amount)) return "the approved amount ${yes.amount ?: "(none)"} is not on the screen"
        return null
    }

    /** Whether this chat is with exactly this person: a yes for "Sam" says nothing about "Sam Work". */
    fun titled(to: String, screen: ScreenSnapshot): Boolean = screen.elements.any { !it.editable && inTitle(it) && words(it.name) == words(to) }

    fun same(a: PersonText, to: String, text: String): Boolean = words(a.to) == words(to) && sameText(a, text)
    fun sameText(a: PersonText, text: String): Boolean = words(a.text) == words(text)

    private fun words(s: String) = s.trim().replace(SPACES, " ")
    private fun inTitle(e: UiElement) = e.bounds.size == 4 && e.bounds[1] <= TITLE_BAND

    /**
     * The target as whole words, whatever its case and spacing: a yes for "Sam" must not cover "Samantha". Scripts written without spaces have
     * no word edges, so there it may sit inside a longer run.
     */
    private fun pattern(target: String): Regex? {
        val all = bare(target)
        if (all.length < 2) return null
        val part = all.take(MATCH_CHARS)
        fun edged(c: Char) = c.isDigit() || c.isLetter() && Character.UnicodeScript.of(c.code) in SPACED_SCRIPTS
        return Regex(
            (if (edged(part.first())) "(?<![\\p{L}\\p{N}])" else "") +
                part.toList().joinToString("\\s*") { Regex.escape(it.toString()) } +
                if (part.length == all.length && edged(part.last())) "(?![\\p{L}\\p{N}])" else "",
            RegexOption.IGNORE_CASE,
        )
    }

    private fun holds(content: String, screen: ScreenSnapshot, typing: String?): Boolean {
        val wanted = bare(content.removeSuffix(CUT))
        fun fits(text: String) = bare(text).let { if (content.endsWith(CUT)) it.startsWith(wanted) else it == wanted }
        return if (typing != null) fits(typing) else screen.elements.any { it.editable && !it.hint && fits(it.name) }
    }

    private fun bare(s: String) = s.filterNot(Char::isWhitespace).lowercase()

    private fun asksForAmount(action: IrrevAction, screen: ScreenSnapshot): Boolean = when (action) {
        IrrevAction.send -> false
        IrrevAction.submit, IrrevAction.delete -> MoneyPage(screen).payable
        IrrevAction.order, IrrevAction.pay, IrrevAction.other -> true
    }

    /** The price a screen asks for. [button] is the label that was pressed. */
    private class Prices(screen: ScreenSnapshot, private val button: String) {
        private val shown = screen.elements.filter { !it.editable && !it.hint }
        private val lists = screen.elements.filter { it.scrollable }

        fun show(approved: String?): Boolean {
            val (value, currency) = approved?.let(Sums::stated) ?: return false
            val price = asked() ?: return false
            // A yes for ₹500 is none for $500. One without a currency was not about one.
            return price.all { it.value.compareTo(value) == 0 && (currency == null || currency == it.currency) }
        }

        /** Every total outside of a list, else the one nearest to the button. Without any total the highest price. Null when a total cannot be read. */
        private fun asked(): List<Sum>? {
            val labels = shown.filter { DetectorWords.TOTAL.containsMatchIn(it.name) }
            if (labels.isEmpty()) return shown.filter(::fixed).flatMap { sums(it.name) }.maxByOrNull { it.value }?.let(::listOf)
            val totals = labels.map { it to (total(it) ?: return null) }
            totals.filter { fixed(it.first) }.takeIf { it.isNotEmpty() }?.let { fixed -> return fixed.map { it.second } }
            val pressed = shown.firstOrNull { it.name.trim() == button }
            return listOf(totals.minBy { (e, _) -> if (pressed == null) -edge(e, 1) else abs(middle(e) - middle(pressed)) }.second)
        }

        private fun total(label: UiElement): Sum? {
            fun behind(text: String) = DetectorWords.TOTAL.findAll(text).firstNotNullOfOrNull { sums(text.substring(it.range.last + 1)).firstOrNull() }
            return behind(label.name) ?: behind(MoneyPage.rowText(label, shown))
        }

        private fun sums(text: String): List<Sum> = Sums.all(text).filterNot { s ->
            DISCOUNT_BEFORE.containsMatchIn(text.substring(maxOf(0, s.range.first - DISCOUNT_WINDOW), s.range.first)) || DISCOUNT_AFTER.containsMatchIn(text.substring(s.range.last + 1))
        }.toList()

        private fun fixed(e: UiElement) = lists.none { inside(e, it) }
        private fun edge(e: UiElement, side: Int) = if (e.bounds.size == 4) e.bounds[side] else 0
        private fun middle(e: UiElement) = (edge(e, 1) + edge(e, 3)) / 2
    }
}
