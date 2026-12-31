package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.engine.screen.ScreenDiagnosis
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.LabelText
import com.shlok.ezer.core.safety.gate.height
import com.shlok.ezer.core.safety.gate.inside
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement

/** What a screen says about money, read once for all its buttons. */
internal class MoneyPage(private val screen: ScreenSnapshot) {
    /** What the page itself says. What somebody typed is not its word. */
    private val shown = screen.elements.filter { !it.editable && !it.hint }
    private val scrolling = screen.elements.filter { it.scrollable }
    private val warning by lazy { ScreenDiagnosis.paymentText(screen.elements.map { it.name }) }
    private val total by lazy { shown.any { DetectorWords.TOTAL.containsMatchIn(it.name) } }
    private val hasDigits = shown.any { it.name.any(Char::isDigit) }
    private val inRow by lazy { if (hasDigits) shown.filter { Sums.any(rowText(it, shown)) } else emptyList() }
    private val sheet by lazy { isSheet() }

    val hasAmount: Boolean by lazy { hasDigits && shown.any { Sums.any(it.name) } }

    /** A payment sheet with something to pay. */
    val asksForMoney: Boolean get() = (total || inRow.isNotEmpty()) && sheet

    /** Why this is a page to pay on, or null. */
    val reason: String? get() = warning ?: "payment sheet with an amount".takeIf { asksForMoney }

    val payable: Boolean get() = inRow.isNotEmpty() && (total || sheet || ScreenDiagnosis.paymentText(shown.map { it.name }) != null)

    /** What "OK" answers here. */
    fun answer(hit: UiElement?): IrrevAction? {
        val asked = screen.elements.mapNotNull { ButtonWords.sentence(it.name) } + shown.filter { it.name.trim().endsWith("?") }.mapNotNull { ButtonWords.question(it.name) }
        if (IrrevAction.pay in asked || asksForMoney) return shown.firstNotNullOfOrNull { questionAbove(it, hit) } ?: IrrevAction.pay
        if (IrrevAction.submit in asked) return IrrevAction.submit
        asked.firstOrNull { it != IrrevAction.order }?.let { return it }
        // An amount in a list says nothing about a button outside of it.
        val amount = total || inRow.any { e -> scrolling.none { inside(e, it) && hit != null && !inside(hit, it) } }
        return IrrevAction.order.takeIf { amount || it in asked }
    }

    /**
     * "Cancel order?" right above the button is what it answers, also on a page where something is paid. A line anywhere else is not: a page
     * could add one to look harmless.
     */
    private fun questionAbove(e: UiElement, hit: UiElement?): IrrevAction? {
        if (e.clickable || !e.name.trim().endsWith("?")) return null
        if (hit != null && hit.bounds.size == 4 && e.bounds.size == 4 && hit.bounds[1] - e.bounds[3] !in -height(e)..QUESTION_NEAR) return null
        return (ButtonWords.sentence(e.name) ?: ButtonWords.question(e.name))?.takeIf { it == IrrevAction.submit || it == IrrevAction.delete }
    }

    private fun isSheet(): Boolean {
        if (shown.any { e -> ButtonWords.squeeze(e.name).let { n -> DetectorWords.SHOPPING.any { it in n } } }) return false
        val goesOn by lazy {
            shown.any { b -> b.clickable && top(b) >= MIDDLE && ButtonWords.squeeze(ButtonWords.withoutJobs(b.name)).let { it in DetectorWords.GENERAL || it.startsWith("pay") } }
        }
        return shown.any { e ->
            if (DetectorWords.CHECKOUT_TOTAL.containsMatchIn(e.name)) return@any true
            val said = ButtonWords.withoutJobs(LabelText.plain(e.name)).replace(DetectorWords.OFFERS, " ").replace(DetectorWords.TOTAL, " ")
            val n = ButtonWords.squeeze(said)
            DetectorWords.SHEET.any { it in n } || DetectorWords.SHEET_WORD.containsMatchIn(said) || DetectorWords.SHEET_ABROAD.any { it in n } ||
                top(e) >= MIDDLE && DetectorWords.WEAK_SHEET.any { it in n } && goesOn
        }
    }

    private fun top(e: UiElement) = if (e.bounds.size == 4) e.bounds[1] else 0

    companion object {
        private const val MIDDLE = 500
        private const val QUESTION_NEAR = 300

        /** The name and what stands to its right in the same row, joined without spaces. */
        fun rowText(start: UiElement, elements: List<UiElement>): String {
            if (start.bounds.size != 4) return start.name
            fun middle(e: UiElement) = (e.bounds[1] + e.bounds[3]) / 2
            fun beside(a: UiElement, b: UiElement) = middle(a) in b.bounds[1]..b.bounds[3]
            return elements.filter { it !== start && it.bounds.size == 4 && it.bounds[0] >= start.bounds[0] && beside(it, start) && beside(start, it) }
                .sortedBy { it.bounds[0] }
                .joinToString("", prefix = start.name) { it.name.filterNot(Char::isWhitespace) }
        }
    }
}
