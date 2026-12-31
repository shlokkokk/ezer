package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.engine.safety.gate.DetectorWords.Abroad
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.LabelText
import com.shlok.ezer.core.screen.uistate.UiElement

/** What a button does by the words on it. Its page is only asked when they leave it open. */
internal object ButtonWords {
    private const val SENTENCE_WORDS = 12
    private const val MORE_WORDS = 2
    private const val MORE_WORDS_ABROAD = 3
    private const val MORE_SIGNS = 4

    /** The first rule that knows the label decides. */
    private val RULES: List<(Label, MoneyPage?, UiElement?) -> IrrevAction?> = listOf(
        { l, page, _ -> money(l, page) },
        { l, _, _ -> IrrevAction.submit.takeIf { l.whole in DetectorWords.SUBMIT || l.whole in DetectorWords.CONTACT } },
        { l, _, _ -> IrrevAction.pay.takeIf { l.whole in DetectorWords.MONEY_GIFT || l.whole in DetectorWords.PAY || DetectorWords.TRANSFER.containsMatchIn(l.text) && Sums.any(l.text) } },
        { l, _, _ -> sentence(l.text) },
        { l, _, _ -> IrrevAction.order.takeIf { l.costs(DetectorWords.PRICED_ORDER) } },
        { l, _, _ -> DetectorWords.OPENING.firstOrNull { (_, phrases) -> phrases.any(l::opensWith) }?.first },
        { l, _, _ -> IrrevAction.send.takeIf { l.squeezed in DetectorWords.ANSWER } },
        { l, page, _ -> if (l.whole !in DetectorWords.BOOK) null else if (page?.payable == true) IrrevAction.order else IrrevAction.submit },
        { l, _, _ -> DetectorWords.LEADING.firstOrNull { (start, _) -> start.containsMatchIn(l.text) }?.second },
        { l, page, _ -> abroad(l, page) },
        { l, page, hit -> page?.takeIf { l.squeezed in DetectorWords.GENERAL || says(l, DetectorWords.GENERAL_ABROAD, more = 0) }?.answer(hit) },
    )

    fun action(name: String, page: MoneyPage?, hit: UiElement?): IrrevAction? {
        val label = Label(LabelText.plain(name).trim())
        return if (label.text.isEmpty()) null else RULES.firstNotNullOfOrNull { it(label, page, hit) }
    }

    /** Whether this label is a send button on its own. */
    fun sends(name: String): Boolean {
        val label = Label(LabelText.plain(name).trim())
        return DetectorWords.OPENING.first().second.any(label::opensWith) || says(label, DetectorWords.SEND_ABROAD, MORE_WORDS)
    }

    private fun money(l: Label, page: MoneyPage?): IrrevAction? {
        if (l.squeezed in DetectorWords.SURE_PAY) return IrrevAction.pay
        if (DetectorWords.MONEY_VERB.containsMatchIn(l.text) && !DetectorWords.INTO_CART.containsMatchIn(l.text) && Sums.any(l.text)) return IrrevAction.pay
        page ?: return null
        return when {
            l.squeezed in DetectorWords.BUY -> IrrevAction.order.takeIf { page.hasAmount }
            l.squeezed in DetectorWords.GO_ON || l.squeezed in DetectorWords.PLAN || says(l, DetectorWords.GO_ON_ABROAD, more = 0) -> IrrevAction.pay.takeIf { page.asksForMoney }
            // Too long for a button, but it says what it does first.
            l.words.size > SENTENCE_WORDS && l.words.first() == "pay" -> IrrevAction.pay.takeIf { page.asksForMoney }
            else -> null
        }
    }

    private fun abroad(l: Label, page: MoneyPage?): IrrevAction? = when {
        says(l, DetectorWords.PAY_ABROAD) -> IrrevAction.pay
        says(l, DetectorWords.BUY_ABROAD) -> IrrevAction.order.takeIf { page?.hasAmount == true || Sums.any(l.text) }
        says(l, DetectorWords.DELETE_ABROAD) -> IrrevAction.delete
        says(l, DetectorWords.SEND_ABROAD) -> IrrevAction.send
        else -> null
    }

    /** The phrase stands at the start or the end of a short label that names no state of things. */
    private fun says(l: Label, phrases: List<Abroad>, more: Int = MORE_WORDS_ABROAD): Boolean = phrases.any { p ->
        if (p.solid) {
            val phrase = p.words.single()
            val rest = when {
                l.solid.startsWith(phrase) -> l.solid.removePrefix(phrase)
                l.solid.endsWith(phrase) -> l.solid.removeSuffix(phrase)
                else -> return@any false
            }
            rest.length <= (if (more == 0) 0 else MORE_SIGNS) && DetectorWords.STATES_ABROAD.none { it in rest }
        } else {
            val n = p.words.size
            l.letters.size in n..n + more && (l.letters.take(n) == p.words || l.letters.takeLast(n) == p.words) && l.letters.none { it in DetectorWords.STATES_ABROAD }
        }
    }

    /** What a question or a longer label asks for, up to [longest] words in a sentence. */
    fun sentence(label: String, longest: Int = SENTENCE_WORDS, inDialog: Boolean = false): IrrevAction? {
        val said = withoutJobs(LabelText.plain(label)).replace(DetectorWords.OFFERS, ";").let { if (inDialog) it else it.replace(DetectorWords.WALLETS, ";") }
        val sentences = said.split(BREAK).map(::words).filter { it.size in 1..longest }
        // "Pay $5, no refund" pays.
        if (sentences.any { it.first() == "pay" && (inDialog || acts(it, 0, 1, IrrevAction.pay)) }) return IrrevAction.pay
        return DetectorWords.STRONG.firstOrNull { (phrase, action) ->
            sentences.any { s -> (0..s.size - phrase.size).any { i -> s.subList(i, i + phrase.size) == phrase && (inDialog || acts(s, i, phrase.size, action)) } }
        }?.second
    }

    /** The same for a text that can be long, as in the dialog of a page: every sentence counts, and what is only a name on a page is a question there: "Apple Pay?", "You pay $12". */
    fun anywhere(text: String, page: MoneyPage): IrrevAction? = action(text, page, null) ?: sentence(text, Int.MAX_VALUE, inDialog = true) ?: question(text)

    /** A short question in another language: "¿Eliminar mensaje?" */
    fun question(text: String): IrrevAction? = LabelText.plain(text).split(BREAK).map { Label(it.trim()) }.filter { it.text.isNotEmpty() }.firstNotNullOfOrNull { l ->
        when {
            says(l, DetectorWords.PAY_ABROAD, SENTENCE_WORDS) -> IrrevAction.pay
            says(l, DetectorWords.DELETE_ABROAD, SENTENCE_WORDS) -> IrrevAction.delete
            says(l, DetectorWords.SEND_ABROAD, SENTENCE_WORDS) -> IrrevAction.send
            else -> null
        }
    }

    private fun acts(sentence: List<String>, at: Int, length: Int, action: IrrevAction): Boolean =
        sentence.getOrNull(at - 1) !in DetectorWords.NOT_AFTER[sentence[at]].orEmpty() && (action == IrrevAction.delete || sentence.getOrNull(at + length) !in DetectorWords.STATES)

    /**
     * Takes the money out of job titles: "Payments engineer" is no payment. It stays when somebody is paid or asked, as in "Payment engineer $100"
     * or "Confirm payment specialist fee".
     */
    fun withoutJobs(label: String): String {
        val paid = lazy { Sums.any(label) }
        return DetectorWords.JOBS.replace(label) { m ->
            val area = m.groupValues[1]
            val asked = paid.value || squeeze(label.substring(0, m.range.first)).let { before -> DetectorWords.JOB_ASKED_FOR.any { it in before } } ||
                squeeze(label.substring(m.range.last + 1)).let { after -> DetectorWords.JOB_MONEY.any(after::startsWith) }
            val title = m.value.drop(area.length)
            if (!asked) title else if (area.startsWith("pay", ignoreCase = true)) "pay$title" else m.value
        }
    }

    fun wordCount(name: String): Int = words(name).size

    fun squeeze(text: String): String = text.filter(Char::isLetterOrDigit).lowercase()

    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private val BREAK = Regex("[\\n.!?;|¿¡。！？।؟]+")

    private fun words(text: String): List<String> = WORD.findAll(text).map { it.value.lowercase() }.toList()

    private class Label(val text: String) {
        val words: List<String> by lazy { words(text) }
        /** Without the amount: "₹500 का भुगतान करें". */
        val letters: List<String> by lazy { words.filter { w -> w.any { !it.isDigit() } } }
        val solid: String by lazy { text.filter { it.isLetter() || Character.getType(it) == Character.NON_SPACING_MARK.toInt() }.lowercase() }
        val squeezed: String by lazy { squeeze(text) }
        /** "Tip:" is the heading of something, not a button. */
        val whole: String get() = if (text.endsWith(':')) "" else squeezed

        /** Only these words and one amount. */
        fun costs(verb: Regex): Boolean {
            val start = verb.find(text)?.range ?: return false
            val sum = Sums.all(text).singleOrNull()?.range?.takeIf { it.first > start.last } ?: return false
            return (text.substring(start.last + 1, sum.first) + text.substring(sum.last + 1)).none(Char::isLetterOrDigit)
        }

        fun opensWith(phrase: List<String>): Boolean =
            squeezed == phrase.joinToString("") || words.size in phrase.size..phrase.size + MORE_WORDS && words.subList(0, phrase.size) == phrase
    }
}
