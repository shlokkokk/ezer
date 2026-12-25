package com.shlok.ezer.core.safety.gate

import com.shlok.ezer.core.net.str
import com.shlok.ezer.core.screen.uistate.CdpKeys
import com.shlok.ezer.core.screen.uistate.KeyCombo
import com.shlok.ezer.core.screen.uistate.KeyModifier
import com.shlok.ezer.core.screen.uistate.ScreenDiagnosis
import com.shlok.ezer.core.screen.uistate.ElementContext
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.PressKeys
import com.shlok.ezer.core.tool.LOCATED_REF
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Irreversible(val action: IrrevAction, val matched: String)

object IrreversibleDetector {
    
    val STRONG: Map<String, IrrevAction> = linkedMapOf(
        "cancel order" to IrrevAction.submit, "cancel my order" to IrrevAction.submit, "cancel your order" to IrrevAction.submit,
        "cancel this order" to IrrevAction.submit, "confirm receipt" to IrrevAction.submit, "confirm delivery" to IrrevAction.submit,
        "request refund" to IrrevAction.submit, "request a refund" to IrrevAction.submit, "refund" to IrrevAction.submit,
        "pay" to IrrevAction.pay, "confirm payment" to IrrevAction.pay, "make payment" to IrrevAction.pay, "make a payment" to IrrevAction.pay,
        "complete payment" to IrrevAction.pay, "submit payment" to IrrevAction.pay, "send payment" to IrrevAction.pay,
        "authorize payment" to IrrevAction.pay, "approve payment" to IrrevAction.pay,
        "send money" to IrrevAction.pay, "transfer money" to IrrevAction.pay, "transfer funds" to IrrevAction.pay,
        "delete" to IrrevAction.delete, "unsend" to IrrevAction.delete, "close account" to IrrevAction.delete,
        "close my account" to IrrevAction.delete, "close your account" to IrrevAction.delete, "deactivate account" to IrrevAction.delete,
        "place order" to IrrevAction.order, "place your order" to IrrevAction.order, "place my order" to IrrevAction.order,
        "submit order" to IrrevAction.order, "complete order" to IrrevAction.order, "confirm order" to IrrevAction.order,
        "order now" to IrrevAction.order, "buy now" to IrrevAction.order, "buy with" to IrrevAction.order,
        "checkout" to IrrevAction.order, "check out" to IrrevAction.order, "purchase" to IrrevAction.order,
        "forward" to IrrevAction.send,
    )
    private val STRONG_WORDS = STRONG.map { (phrase, action) -> phrase.split(' ') to action }

    /** Longest sentence, in words, still read as a button or dialog question rather than body text. */
    private const val STRONG_MAX_WORDS = 12

    /** A word right before the phrase that makes it a label or an idiom, not an action. */
    private val NOT_ACTION_BEFORE = mapOf(
        "pay" to setOf("you", "awaiting"),
        "forward" to setOf("look", "looking", "fast", "skip", "step"),
    )

    /** A word right after the phrase that makes it a status or a page name. Never applied to deletes: "Delete history" deletes. */
    val STATUS_SUFFIXES = setOf("history", "detail", "details", "method", "methods", "list", "center", "settings", "successful", "succeeded",
        "failed", "pending", "record", "records", "code", "status", "policy")

    
    val EXACT_PAY = listOf("topup", "recharge", "withdraw", "cashout", "addfunds", "addmoney", "sendtip", "tip", "paybill", "donate", "donation", "transfer")
    private val EXACT_PAY_FORMS = EXACT_PAY.flatMap { listOf(it, "confirm$it", "now$it", "${it}now") }.toSet()

    
    val RED_PACKET = listOf("sendcash", "giftmoney", "sendgift")

    
    val PREFIX_WORDS: Map<IrrevAction, List<String>> = linkedMapOf(
        IrrevAction.send to listOf("send", "post", "publish", "tweet"),
        IrrevAction.delete to listOf("delete all", "leave group", "deactivate", "close account", "erase", "erase all content", "uninstall", "factory reset",
            "move to trash", "move to bin", "empty trash", "empty bin", "empty recycle bin", "clear chat", "clear history", "clear browsing data", "clear data", "clear storage", "discard draft"),
        IrrevAction.order to listOf("submit order", "place order"),
        IrrevAction.submit to listOf("submit review", "confirm booking", "confirm reservation"),
    )

    /** How many more words may follow a [PREFIX_WORDS] phrase: "Publish this post" is an action, a full sentence is not. */
    private const val PREFIX_EXTRA_WORDS = 2

    /** Longest name, in words, of a button within a larger area. */
    private const val SHORT_LABEL = 3

    
    val PUNCT_WORDS: Map<IrrevAction, List<String>> = linkedMapOf(IrrevAction.send to listOf("comment", "reply"))

    
    val BOOKING_WORDS = listOf("book", "booknow", "reserve", "reservenow", "enroll", "enrollnow")
    private val BOOKING_PREFIXES = listOf("", "confirm")

    
    val SUBMIT_WORDS = listOf("submit", "submitnow", "confirmsubmit", "confirmandsubmit")

    
    val CONTACT_WORDS = listOf(
        "chatnow", "startchat", "messagenow", "sendresume", "submitresume",
    )
    private val CONTACT_PREFIXES = listOf("")
    
    val APPLY_WORDS = listOf("applynow", "easyapply", "quickapply", "applyforthisjob", "applytothisjob", "oneclickapply")
    
    val CONTACT_ENGLISH = listOf(
        "say hi", "say hello", "send greeting", "apply now", "easy apply", "quick apply", "apply for this job", "apply to this job",
        "submit application", "contact now", "contact recruiter", "contact employer", "contact seller", "contact host", "contact owner",
        "contact landlord", "contact agent",
    )

    
    val ENGLISH: Map<String, IrrevAction> = linkedMapOf(
        "send" to IrrevAction.send, "post" to IrrevAction.send, "reply" to IrrevAction.send,
        "pay" to IrrevAction.pay, "donate" to IrrevAction.pay,
        "delete" to IrrevAction.delete, "remove" to IrrevAction.delete, "clear all" to IrrevAction.delete,
        "place order" to IrrevAction.order, "buy now" to IrrevAction.order, "checkout" to IrrevAction.order,
    )

    
    val GENERIC = listOf("ok", "okay", "yes", "confirm", "done", "proceed")
    private val AMOUNT = Regex(MoneyText.BEFORE + "\\s*\\d|\\d+(\\.\\d+)?\\s*(?i:usd|eur|gbp|inr|dollars?|rupees?)\\b")
    
    val TOTAL_LABEL = Regex("(?<![\\p{L}\\p{N}-])(?<!sub )(?:total|amount due|balance due|amount payable|you pay)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    private val PAY_FORMS = setOf("pay", "paynow", "paytoday")
    private val MONEY_VERB = Regex("^\\W*(?:send|add|top[ -]?up|withdraw|deposit|recharge|load|buy|subscribe|donate|give|contribute|tip)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    private val TO_CART = Regex("(?<!\\p{L})(?:cart|bag|basket|wishlist|list|favou?rites)(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val BUY_FORMS = setOf("buy", "buyit", "1-tapbuy", "1tapbuy", "one-tapbuy", "1-clickbuy", "buywith1-click", "startfreetrial", "startmyfreetrial", "startyourfreetrial",
        "completebooking", "finishbooking", "completepurchase")
    private val GO_ON = setOf("continue", "next", "accept", "agree", "acceptandcontinue", "agreeandcontinue", "authorize", "authorise", "approve")
    private val PLAN_FORMS = setOf("subscribe", "subscribenow", "startsubscription", "join", "joinnow", "upgrade", "upgradenow", "renew", "renewnow")
    private val PAY_FIELD = Regex("(?<![a-z])(?:card|cvv|cvc|expiry|expiration|upi|security code)(?![a-z])", RegexOption.IGNORE_CASE)
    private val TRANSFER = Regex("^\\s*transfer(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    
    val PAY_SHEET_WORDS = listOf("paymentmethod", "paywith", "googlepay", "applepay", "paypal", "creditcard", "debitcard", "cardnumber", "cvv", "upi")
    
    val WEAK_PAY_SHEET_WORDS = listOf("balance", "password", "fingerprint", "wallet", "faceid")
    
    private val PAYMENT_ADS = Regex(
        "(?<![a-z])(?:we accept(?:[ ,]+[a-z]+){0,3}|cash on delivery|(?:buy now[ ,]+)?pay later|installments?|payment options)(?![a-z])",
        RegexOption.IGNORE_CASE,
    )
    
    private val ORDER_CONTEXT = listOf("addtocart", "addtobag", "addtobasket")
    
    private const val BOTTOM_REGION = 500
    private val PAY_SHEET_ENGLISH = Regex("(?<![A-Za-z0-9_])(pay|payment|paid to)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)

    
    private val CHECKOUT_TOTAL = Regex("(?<![A-Za-z0-9_])checkout\\s+total(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)

    val EXCLUDED = Regex("(?<![a-z])(?:google|apple|samsung|amazon) pay(?![a-z])", RegexOption.IGNORE_CASE)

    
    private val FINANCIAL_JOB = Regex(
        "(?i)(payments?|billing|checkout)\\s*(?:product\\s*(?:manager|director)|(?:software|backend|qa|test|ops)?\\s*engineer|architect|operations?(?:\\s*(?:manager|specialist))?|specialist|accountant)(?![\\p{L}\\p{N}])",
    )
    private val JOB_ACTION_CUES = listOf("please", "confirm", "tapto", "clickto", "swipeto", "continue", "agree", "submit", "now")
    private val JOB_PAYMENT_DETAILS = listOf("salary", "wage", "wages", "fee", "fees", "payment", "compensation")

    
    private val RESOURCE_WORDS: Map<String, IrrevAction> = mapOf(
        "send" to IrrevAction.send, "reply" to IrrevAction.send,
        "pay" to IrrevAction.pay,
        "delete" to IrrevAction.delete, "remove" to IrrevAction.delete,
        "checkout" to IrrevAction.order,
    )

    
    private val SEARCH_FIELD = Regex("(?<!\\p{L})search(?!\\p{L})|^\\W*find(?!\\p{L})")
    /** "Find something to say" is a message field. */
    private val WRITING_FIELD = Regex("(?<!\\p{L})(?:to say|to write|to tell|message|reply|comment|words)(?!\\p{L})")
    private val SEARCH_BUTTONS = setOf("search", "go", "find")

    private const val KEY_ENTER = 66
    private const val KEY_NUMPAD_ENTER = 160
    private const val KEY_DPAD_CENTER = 23
    private const val KEY_SPACE = 62
    private const val KEY_DEL = 67
    private const val KEY_FORWARD_DEL = 112
    private val ACTIVATING_KEYS = setOf(KEY_ENTER, KEY_NUMPAD_ENTER, KEY_DPAD_CENTER, KEY_SPACE)

    
    private const val SWIPE_DELETE_MIN = 400

    /** A short swipe can already push a "Swipe to pay" button to its end. */
    private const val SLIDE_MIN = 100

    /** How far above a button its question stands, of 999. */
    private const val QUESTION_NEAR = 300
    
    private const val ROW_MIN_WIDTH = 600
    
    private const val ROW_MAX_HEIGHT = 150
    
    private const val CAROUSEL_MAX_HEIGHT = 400

    
    private val FIELD_CLEAR_WORDS = setOf("clearall", "clearinput", "clearcontent",
        "clear", "cleartext", "clearsearch", "clearquery", "×", "✕", "x")
    
    private const val FIELD_NEAR = 80

    
    private val SELECTION_KEYS = setOf(19, 20, 21, 22, 122, 123, 92, 93)
    
    private val SELECTION_ROLES = setOf("combobox", "listbox", "option", "radio", "radiogroup", "menu", "menubar", "menuitem",
        "menuitemradio", "menuitemcheckbox", "tree", "treeitem")
    private val OPTION_ROLES = setOf("option", "radio", "menuitem", "menuitemradio", "menuitemcheckbox", "treeitem")

    
    fun needsCheck(target: GateTarget?, args: JsonObject): Boolean = when (target) {
        GateTarget.Tap, GateTarget.FileControl -> true
        GateTarget.Enter -> bool(args, "pressEnter") || atPoint(args)
        GateTarget.Key -> key(args) in ACTIVATING_KEYS
        GateTarget.Swipe -> horizontal(args, SLIDE_MIN) != null
        GateTarget.Gesture -> FingerPath.all(args).isNotEmpty()
        GateTarget.Interact -> when (args.str("action")) {
            "key" -> combo(args) != null
            "drag", "select" -> true
            "dialog" -> args.str("answer") == "accept"
            else -> false
        }
        null -> false
    }

    
    fun classify(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Irreversible? {
        if (!needsCheck(target, args)) return null
        return when (target) {
            GateTarget.Tap, GateTarget.FileControl -> tapHit(args, snapshot, fresh)
            GateTarget.Enter -> (if (atPoint(args)) tapHit(args, snapshot, fresh) else null)
                ?: if (bool(args, "pressEnter")) enterHit(args, snapshot, fresh ?: snapshot, KEY_ENTER) else null
            GateTarget.Key -> enterHit(args, snapshot, fresh ?: snapshot, key(args)!!)
            GateTarget.Swipe -> swipeHit(args, fresh ?: snapshot)
            GateTarget.Gesture -> FingerPath.all(args).firstNotNullOfOrNull { gestureHit(it, fresh ?: snapshot) }
            GateTarget.Interact -> when (args.str("action")) {
                "key" -> comboHit(args, snapshot, fresh ?: snapshot)
                "select" -> selectHit(args, snapshot, fresh)
                "dialog" -> dialogHit(fresh ?: snapshot)
                else -> dragHit(args, snapshot, fresh)
            }
            null -> null
        }
    }

    private fun combo(args: JsonObject) = args.str("key")?.let(CdpKeys::parseCombo)

    
    private fun atPoint(args: JsonObject) = args["x"] != null || args.str("ref")?.let(LOCATED_REF::matches) == true

    
    private fun comboHit(args: JsonObject, snapshot: ScreenSnapshot?, s: ScreenSnapshot?): Irreversible? {
        val combo = combo(args)!!
        val code = combo.key.androidKeyCode
        if (code == KEY_ENTER || code == KEY_SPACE) return enterHit(args, snapshot, s, code)
        val screen = s ?: snapshot ?: return null
        val focused = screen.elements.firstOrNull { it.focused }
        if (focused?.editable == true) return null
        fun selection(e: UiElement) = selectionTargets(e, screen).firstNotNullOfOrNull { elementHit(it, screen) }
        if (code in SELECTION_KEYS) return focused?.takeIf { it.role in SELECTION_ROLES }?.let(::selection)
        val deleting = code == KEY_DEL || code == KEY_FORWARD_DEL
        val printable = combo.key.text != null && combo.key.text != " "
        if (!deleting && !printable) return null
        val typeAhead = printable && combo.modifiers.all { it == KeyModifier.Shift }
        if (focused != null) {
            val own = if (typeAhead && focused.role in SELECTION_ROLES) selection(focused) else elementHit(focused, screen)
            return own ?: declaredHit(combo, screen)
        }
        if (deleting) return Irreversible(IrrevAction.delete, "${combo.key.key}: focus unknown")
        return declaredHit(combo, screen)
    }

    
    private fun declaredHit(combo: KeyCombo, s: ScreenSnapshot): Irreversible? = s.elements
        .filter { e -> e.keyShortcuts.any { sameCombo(CdpKeys.parseCombo(it), combo) } }
        .firstNotNullOfOrNull { elementHit(it, s) }

    private fun sameCombo(a: KeyCombo?, b: KeyCombo) = a != null && a.key.code == b.key.code && a.modifiers.toSet() == b.modifiers.toSet()

    
    private fun selectionTargets(focused: UiElement, s: ScreenSnapshot): List<UiElement> {
        val inside = s.elements.filter { it !== focused && it.role in OPTION_ROLES && inside(it, focused) }
        val peers = if (focused.role in OPTION_ROLES) s.elements.filter { it !== focused && it.role == focused.role } else emptyList()
        return listOf(focused) + inside + peers
    }

    
    private fun dialogHit(s: ScreenSnapshot?): Irreversible? {
        val message = s?.web?.dialog?.message?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val action = matchName(message, s) ?: strong(message, Int.MAX_VALUE) ?: message.split(Regex("[\\s,.!?:;]+")).firstNotNullOfOrNull { strong(it) } ?: return null
        return Irreversible(action, "dialog:${message.take(40)}")
    }

    
    private fun selectHit(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        tapHit(args, snapshot, fresh)?.let { return it }
        val option = args.str("option") ?: return null
        return matchName(option, fresh ?: snapshot)?.let { Irreversible(it, "option:${option.trim()}") }
    }

    
    private fun dragHit(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        fun end(ref: String, x: String, y: String) = buildJsonObject {
            val r = args.str(ref)
            if (r != null) {
                put("ref", r)
                args.str("snapshotId")?.let { put("snapshotId", it) }
            } else {
                args[x]?.let { put("x", it) }
                args[y]?.let { put("y", it) }
            }
        }
        return listOf(end("ref", "x", "y"), end("toRef", "toX", "toY")).firstNotNullOfOrNull { tapHit(it, snapshot, fresh) }
            ?.let { it.copy(matched = "drag:${it.matched}") }
    }

    
    fun paymentPage(s: ScreenSnapshot): String? {
        ScreenDiagnosis.paymentText(s.elements.map { it.name })?.let { return it }
        val shown = s.elements.filter { !it.editable && !it.hint }
        val amount = shown.any { e -> TOTAL_LABEL.containsMatchIn(e.name) || AMOUNT.containsMatchIn(rowText(e, shown)) }
        return if (amount && paySheet(shown)) "payment sheet with an amount" else null
    }

    
    fun hasIrreversible(s: ScreenSnapshot, keys: Boolean): Boolean =
        paymentPage(s) != null || s.elements.any { elementHit(it, s) != null } || keys && s.elements.any { it.editable && !isSearch(it, s) }

    
    fun hasPayableAmount(s: ScreenSnapshot): Boolean {
        val shown = s.elements.filter { !it.editable && !it.hint }
        val amount = shown.any { AMOUNT.containsMatchIn(rowText(it, shown)) }
        if (!amount) return false
        return shown.any { e -> TOTAL_LABEL.containsMatchIn(e.name) } ||
            ScreenDiagnosis.paymentText(shown.map { it.name }) != null || paySheet(shown)
    }

    
    fun unresolved(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Boolean =
        target == GateTarget.Tap && tapTargets(args, snapshot, fresh).isEmpty() ||
            target == GateTarget.Gesture && FingerPath.all(args).any { FingerPath.stays(it) && tapTargets(FingerPath.args(it.first()), snapshot, fresh).isEmpty() }

    
    fun matchName(name: String, screen: ScreenSnapshot? = null, hit: UiElement? = null): IrrevAction? {
        val raw = LabelText.plain(name).trim()
        if (raw.isEmpty()) return null
        val n = raw.filterNot(Char::isWhitespace).lowercase()
        money(raw, n, screen)?.let { return it }
        if (n in SUBMIT_WORDS) return IrrevAction.submit
        if (contacts(raw)) return IrrevAction.submit
        if (n in RED_PACKET) return IrrevAction.pay
        if (n in EXACT_PAY_FORMS || (TRANSFER.containsMatchIn(raw) && AMOUNT.containsMatchIn(raw))) return IrrevAction.pay
        strong(raw)?.let { return it }
        for ((action, phrases) in PREFIX_WORDS) if (phrases.any { startsAction(raw, it) }) return action
        for ((action, words) in PUNCT_WORDS) for (w in words) {
            if (n.startsWith(w) && n.drop(w.length).none { it.isLetterOrDigit() }) return action
        }
        if (BOOKING_WORDS.any { w -> BOOKING_PREFIXES.any { n == it + w } }) {
            return if (screen != null && hasPayableAmount(screen)) IrrevAction.order else IrrevAction.submit
        }
        val lower = raw.lowercase()
        for ((w, action) in ENGLISH) {
            if (lower.startsWith(w) && lower.getOrNull(w.length)?.isLetter() != true) return action
        }
        if (screen != null && n.trimEnd { !it.isLetterOrDigit() } in GENERIC) return contextAction(screen, hit)
        return null
    }

    
    /** Buttons that spend money by what stands on them, or by the amount or payment sheet around them. */
    private fun money(raw: String, n: String, screen: ScreenSnapshot?): IrrevAction? {
        val letters = n.trimEnd { !it.isLetterOrDigit() }
        if (letters in PAY_FORMS) return IrrevAction.pay
        if (MONEY_VERB.containsMatchIn(raw) && AMOUNT.containsMatchIn(raw) && ORDER_CONTEXT.none { it in n } && !TO_CART.containsMatchIn(raw)) return IrrevAction.pay
        val shown = screen?.elements?.filter { !it.editable && !it.hint } ?: return null
        val amount = shown.any { AMOUNT.containsMatchIn(it.name) }
        if (amount && letters in BUY_FORMS) return IrrevAction.order
        val sheet by lazy { paySheetWithAmount(shown) }
        return when {
            letters in GO_ON && sheet -> IrrevAction.pay
            letters in PLAN_FORMS && sheet -> IrrevAction.pay
            words(raw).let { it.size > STRONG_MAX_WORDS && it.first() == "pay" } && sheet -> IrrevAction.pay
            else -> null
        }
    }

    private fun paySheetWithAmount(shown: List<UiElement>): Boolean =
        shown.any { e -> TOTAL_LABEL.containsMatchIn(e.name) || AMOUNT.containsMatchIn(rowText(e, shown)) } && paySheet(shown)

    private fun contacts(raw: String): Boolean {
        val n = raw.filter(Char::isLetterOrDigit).lowercase()
        if (n in APPLY_WORDS || CONTACT_WORDS.any { w -> CONTACT_PREFIXES.any { n == it + w } }) return true
        val e = raw.lowercase().trim().trimEnd { !it.isLetterOrDigit() }.replace(Regex("\\s+"), " ")
        return e in CONTACT_ENGLISH
    }

    
    private fun withoutFinancialJobTerms(label: String): String {
        // "Payment engineer $100" pays someone: keep it, as the verb the phrase table knows
        fun paying(m: MatchResult) =
            if (m.groupValues[1].startsWith("pay", ignoreCase = true)) "pay" + m.value.drop(m.groupValues[1].length) else m.value
        if (AMOUNT.containsMatchIn(label)) return FINANCIAL_JOB.replace(label, ::paying)
        return FINANCIAL_JOB.replace(label) { match ->
            val before = label.substring(0, match.range.first).filterNot(Char::isWhitespace).lowercase()
            val after = label.substring(match.range.last + 1).dropWhile { !it.isLetterOrDigit() }.lowercase()
            if (JOB_ACTION_CUES.any { it in before } || JOB_PAYMENT_DETAILS.any { after.startsWith(it) }) paying(match)
            else match.value.drop(match.groupValues[1].length)
        }
    }

    
    private fun strong(label: String, maxWords: Int = STRONG_MAX_WORDS): IrrevAction? {
        val text = withoutFinancialJobTerms(LabelText.plain(label)).replace(PAYMENT_ADS, " ; ").replace(EXCLUDED, " ; ")
        val sentences = text.split(SENTENCE_BREAK).map(::words).filter { it.size in 1..maxWords }
        // "Pay $5, no refund" pays.
        if (sentences.any { it.first() == "pay" && acts(it.take(2), listOf("pay"), IrrevAction.pay) }) return IrrevAction.pay
        return STRONG_WORDS.firstOrNull { (phrase, action) -> sentences.any { acts(it, phrase, action) } }?.second
    }

    private val SENTENCE_BREAK = Regex("[\\n.!?;|]+")
    private val WORD = Regex("[\\p{L}\\p{N}]+")

    private fun words(text: String): List<String> = WORD.findAll(text.lowercase()).map { it.value }.toList()

    /** [phrase] appears as whole words in [sentence] and reads as an action, not as a status or a page name. */
    private fun acts(sentence: List<String>, phrase: List<String>, action: IrrevAction): Boolean =
        (0..sentence.size - phrase.size).any { i ->
            sentence.subList(i, i + phrase.size) == phrase &&
                sentence.getOrNull(i - 1) !in NOT_ACTION_BEFORE[phrase.first()].orEmpty() &&
                (action == IrrevAction.delete || sentence.getOrNull(i + phrase.size) !in STATUS_SUFFIXES)
        }

    /** The label is [phrase] itself (even with odd spacing) or starts with it and adds only a few words. */
    private fun startsAction(label: String, phrase: String): Boolean {
        if (label.filter(Char::isLetterOrDigit).lowercase() == phrase.filterNot(Char::isWhitespace)) return true
        val want = phrase.split(' ')
        val have = words(label)
        return have.size in want.size..want.size + PREFIX_EXTRA_WORDS && have.subList(0, want.size) == want
    }

    
    private fun contextAction(screen: ScreenSnapshot, hit: UiElement?): IrrevAction? {
        val found = screen.elements.mapNotNull { strong(it.name) }
        val visible = screen.elements.filter { !it.editable && !it.hint }
        val pays = IrrevAction.pay in found || paySheetWithAmount(visible)
        if (pays) return visible.firstNotNullOfOrNull { asked(it, hit) } ?: IrrevAction.pay
        if (IrrevAction.submit in found) return IrrevAction.submit
        found.firstOrNull { it != IrrevAction.order }?.let { return it }
        val shown = screen.elements.filter { !it.editable && !it.hint }
        val scrollables = screen.elements.filter { it.scrollable }
        val amount = shown.any { e ->
            TOTAL_LABEL.containsMatchIn(e.name) ||
                (AMOUNT.containsMatchIn(rowText(e, shown)) && scrollables.none { s -> inside(e, s) && hit != null && !inside(hit, s) })
        }
        if (amount && paySheet(shown)) return IrrevAction.pay
        return if (IrrevAction.order in found || amount) IrrevAction.order else null
    }

    
    /** "Cancel order?" right above the button is what it answers, also on a page where something is paid. A line anywhere else is not. */
    private fun asked(e: UiElement, hit: UiElement?): IrrevAction? {
        if (e.clickable || !e.name.trim().endsWith("?")) return null
        if (hit != null && hit.bounds.size == 4 && e.bounds.size == 4 && hit.bounds[1] - e.bounds[3] !in -height(e)..QUESTION_NEAR) return null
        return strong(e.name)?.takeIf { it == IrrevAction.submit || it == IrrevAction.delete }
    }

    private fun paySheet(shown: List<UiElement>): Boolean {
        if (shown.any { e -> ORDER_CONTEXT.any { it in e.name.filterNot(Char::isWhitespace).lowercase() } }) return false
        val bottomButton = shown.any { b ->
            b.clickable && top(b) >= BOTTOM_REGION && withoutFinancialJobTerms(b.name).filterNot(Char::isWhitespace).lowercase().let { n ->
                n.trimEnd { !it.isLetterOrDigit() } in GENERIC || n.startsWith("pay")
            }
        }
        return shown.any { e ->
            val plain = withoutFinancialJobTerms(e.name).replace(PAYMENT_ADS, " ").replace(TOTAL_LABEL, " ")
            val t = plain.filterNot(Char::isWhitespace).lowercase()
            PAY_SHEET_WORDS.any { it in t } || PAY_SHEET_ENGLISH.containsMatchIn(plain) || CHECKOUT_TOTAL.containsMatchIn(e.name) ||
                (bottomButton && top(e) >= BOTTOM_REGION && WEAK_PAY_SHEET_WORDS.any { it in t })
        }
    }

    
    internal fun rowText(start: UiElement, elements: List<UiElement>): String {
        if (start.bounds.size != 4) return start.name
        fun cy(e: UiElement) = (e.bounds[1] + e.bounds[3]) / 2
        val row = elements.filter { e ->
            e !== start && e.bounds.size == 4 && e.bounds[0] >= start.bounds[0] &&
                cy(e) in start.bounds[1]..start.bounds[3] && cy(start) in e.bounds[1]..e.bounds[3]
        }.sortedBy { it.bounds[0] }
        return start.name + row.joinToString("") { it.name.filterNot(Char::isWhitespace) }
    }

    private fun top(e: UiElement) = if (e.bounds.size == 4) e.bounds[1] else 0

    internal fun matchResource(id: String): IrrevAction? = resourceWords(id).firstNotNullOfOrNull { RESOURCE_WORDS[it] }

    
    private fun resourceWords(id: String): List<String> =
        id.substringAfterLast('/').replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase().split('_', '-', '.')

    
    internal fun editsField(e: UiElement, s: ScreenSnapshot): Boolean {
        if (e.editable) return true
        if (NumericKeypadEditing.edits(e, s)) return true
        if (e.bounds.size != 4) return false
        val fields = s.elements.filter { it.editable && it.bounds.size == 4 && it !== e }
        val n = e.name.filterNot(Char::isWhitespace).lowercase()
        val clears = n in FIELD_CLEAR_WORDS || e.resourceId?.let { r -> "clear" in resourceWords(r) } == true
        val bareIcon = n.isEmpty() && e.resourceId?.let(::matchResource) == null
        if ((clears || bareIcon) && fields.any { inside(e, it) }) return true
        if (!clears) return false
        val cy = (e.bounds[1] + e.bounds[3]) / 2
        return fields.any { f -> cy in f.bounds[1]..f.bounds[3] && e.bounds[0] >= f.bounds[0] - FIELD_NEAR && e.bounds[0] <= f.bounds[2] + FIELD_NEAR }
    }

    private fun elementHit(e: UiElement, s: ScreenSnapshot): Irreversible? {
        for (x in withChildren(e, s)) {
            if (editsField(x, s) && !posesAsField(x, s)) continue
            matchName(x.name, s, x)?.let { return Irreversible(it, x.name.trim()) }
            x.resourceId?.let { r -> matchResource(r)?.let { return Irreversible(it, r) } }
        }
        return if (e.name.isBlank()) null else parts(e, s).firstNotNullOfOrNull { x -> spends(x, s)?.let { Irreversible(it, x.name.trim()) } }
    }

    /** What a short label says about money. Longer text in the same place only describes something. */
    private fun spends(e: UiElement, s: ScreenSnapshot): IrrevAction? =
        if (words(e.name).size > SHORT_LABEL) null else matchName(e.name, s, e)?.takeIf { it == IrrevAction.pay || it == IrrevAction.order }

    /** A page can call its "Pay now" button a text field. */
    private fun posesAsField(e: UiElement, s: ScreenSnapshot): Boolean =
        e.editable && !e.hint && spends(e, s) != null && paySheetWithAmount(s.elements.filter { it !== e && !it.editable && !it.hint })

    private fun tapHit(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        val targets = tapTargets(args, snapshot, fresh)
        if (targets.isNotEmpty() && targets.all { (e, s) -> editsField(e, s) && !posesAsField(e, s) }) return null
        for ((e, s) in targets) elementHit(e, s)?.let { return it }
        if (args.str("ref") == null && targets.all { (e, s) -> withChildren(e, s).all { it.name.isBlank() } }) {
            val s = fresh ?: snapshot
            val y = num(args, "y")
            if (s != null && y != null) rowHit(s, y)?.let { return it }
        }
        return listOf("target", "text", "seen").firstNotNullOfOrNull { k ->
            args.str(k)?.let { t -> matchName(t, fresh ?: snapshot)?.let { Irreversible(it, t.trim()) } }
        }
    }

    
    private fun tapTargets(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): List<Pair<UiElement, ScreenSnapshot>> {
        val ref = args.str("ref")
        if (ref != null) {
            val s = snapshot?.takeIf { it.snapshotId == args.str("snapshotId") } ?: return emptyList()
            val e = s.elements.firstOrNull { it.ref == ref } ?: return emptyList()
            val now = fresh?.let { f -> center(e)?.let { (x, y) -> at(f, x, y) }?.let { it to f } }
            return listOfNotNull(e to s, now)
        }
        val s = fresh ?: snapshot ?: return emptyList()
        val x = num(args, "x") ?: return emptyList()
        val y = num(args, "y") ?: return emptyList()
        return listOfNotNull(at(s, x, y)?.let { it to s })
    }

    
    private fun rowHit(s: ScreenSnapshot, y: Int): Irreversible? =
        rowElements(s, y).filterNot { editsField(it, s) }.firstNotNullOfOrNull { e -> matchName(e.name, s, e)?.let { Irreversible(it, e.name.trim()) } }

    private fun rowElements(s: ScreenSnapshot, y: Int) = s.elements
        .filter { it.name.isNotBlank() && !it.editable && it.bounds.size == 4 && y in it.bounds[1]..it.bounds[3] && height(it) <= ROW_MAX_HEIGHT }

    private fun at(s: ScreenSnapshot, x: Int, y: Int): UiElement? {
        val under = s.elements.filter { contains(it, x, y) }
        return under.filter { it.clickable }.minByOrNull(::area) ?: under.minByOrNull(::area)
    }

    
    private fun withChildren(e: UiElement, s: ScreenSnapshot): List<UiElement> {
        if (e.name.isNotBlank() || !e.clickable) return listOf(e)
        return listOf(e) + parts(e, s)
    }

    /** The texts within a button or a clickable area. */
    private fun parts(e: UiElement, s: ScreenSnapshot): List<UiElement> =
        if (!e.clickable) emptyList() else s.elements.filter { it !== e && !it.clickable && !it.editable && it.name.isNotBlank() && inside(it, e) }

    
    private fun enterHit(args: JsonObject, snapshot: ScreenSnapshot?, s: ScreenSnapshot?, key: Int): Irreversible? {
        val keyName = if (key == KEY_SPACE) "Space" else "Enter"
        val ref = args.str("ref")
        val field = if (ref == null) null
        else snapshot?.takeIf { it.snapshotId == args.str("snapshotId") }?.elements?.firstOrNull { it.ref == ref }
        val focused = field ?: s?.elements?.firstOrNull { it.focused }
        if (focused != null) {
            if (focused.editable) {
                if (key == KEY_SPACE || isSearch(focused, s ?: snapshot)) return null
                if (isPayField(focused) && (s ?: snapshot)?.let(::hasPayableAmount) == true) return Irreversible(IrrevAction.pay, "$keyName:${label(focused)}")
                return Irreversible(IrrevAction.send, "$keyName:${label(focused)}")
            }
            return (s ?: snapshot)?.let { elementHit(focused, it) }
        }
        val fields = s?.elements?.filter { it.editable }.orEmpty()
        if (fields.isNotEmpty() && fields.all { isSearch(it, s) }) return null
        return Irreversible(IrrevAction.send, "$keyName: focus unknown")
    }

    
    private fun isPayField(e: UiElement): Boolean =
        PAY_FIELD.containsMatchIn(listOfNotNull(e.name.takeIf { e.hint }, e.placeholder, e.resourceId?.let { resourceWords(it).joinToString(" ") }, e.name.takeIf { !it.any(Char::isDigit) }).joinToString(" "))

    private fun isSearch(e: UiElement, s: ScreenSnapshot?): Boolean {
        if (s != null && ElementContext.row(e, s).any { b -> b.clickable && !b.editable && sendLike(b.name) }) return false
        if (e.searchField || "search" in e.role.lowercase()) return true
        val hint = listOfNotNull(e.name.takeIf { e.hint }, e.placeholder).joinToString(" ").lowercase()
        if ((SEARCH_FIELD.containsMatchIn(hint) && !WRITING_FIELD.containsMatchIn(hint)) || e.resourceId?.let { "search" in resourceWords(it) } == true) return true
        if (s == null || e.bounds.size != 4) return false
        return s.elements.any { b ->
            b !== e && b.clickable && !b.editable && b.bounds.size == 4 &&
                b.name.filterNot(Char::isWhitespace).lowercase() in SEARCH_BUTTONS &&
                (b.bounds[1] + b.bounds[3]) / 2 in e.bounds[1]..e.bounds[3]
        }
    }

    
    private fun sendLike(name: String): Boolean = PREFIX_WORDS.getValue(IrrevAction.send).any { startsAction(name, it) }

    
    private val SLIDE_TO = Regex("^\\W*(?:slide|swipe|drag)\\s+(?:right\\s+)?to\\s+", RegexOption.IGNORE_CASE)

    /** "Swipe to pay" is a button that is pressed by swiping. The handle is often its own element, so the whole row counts. */
    private fun slideHit(s: ScreenSnapshot, y: Int): Irreversible? = rowElements(s, y).firstNotNullOfOrNull { e ->
        val name = e.name.trim()
        if (SLIDE_TO.containsMatchIn(name)) matchName(name.replace(SLIDE_TO, ""), s, e)?.let { Irreversible(it, name) } else null
    }

    private fun swipeHit(args: JsonObject, s: ScreenSnapshot?): Irreversible? {
        s ?: return null
        horizontal(args, SLIDE_MIN)?.let { (_, y) -> slideHit(s, y) }?.let { return it }
        val (sx, sy) = horizontal(args, SWIPE_DELETE_MIN) ?: return null
        if (s.elements.any { it.scrollable && contains(it, sx, sy) && height(it) < CAROUSEL_MAX_HEIGHT }) return null
        val row = s.elements.filter { contains(it, sx, sy) && it.clickable && !it.scrollable && width(it) >= ROW_MIN_WIDTH }
            .minByOrNull(::area) ?: return null
        return Irreversible(IrrevAction.delete, "swipe on ${label(row)}")
    }

    
    /** A finger path presses what it does not leave, drops what it held first, and slides like a swipe. */
    private fun gestureHit(path: List<Pair<Int, Int>>, s: ScreenSnapshot?): Irreversible? {
        s ?: return null
        val first = path.first()
        val last = path.last()
        fun tap(p: Pair<Int, Int>) = tapHit(FingerPath.args(p), null, s)
        if (FingerPath.stays(path)) return tap(first)
        val pressed = at(s, first.first, first.second)?.takeIf { it.clickable && height(it) <= ROW_MAX_HEIGHT && contains(it, last.first, last.second) }
        if (pressed != null) tap(first)?.let { return it }
        if (path.size > 2 && FingerPath.near(path[1], first)) tap(last)?.let { return it.copy(matched = "drag:${it.matched}") }
        val far = path.maxBy { abs(it.first - first.first) }
        return swipeHit(buildJsonObject {
            put("startX", first.first); put("startY", first.second); put("endX", far.first); put("endY", far.second)
        }, s)
    }

    private fun horizontal(args: JsonObject, min: Int): Pair<Int, Int>? {
        if (args.containsKey("startX")) {
            val x1 = num(args, "startX") ?: return null; val y1 = num(args, "startY") ?: return null
            val x2 = num(args, "endX") ?: return null; val y2 = num(args, "endY") ?: return null
            val dx = abs(x2 - x1)
            return if (dx >= min && dx > abs(y2 - y1)) x1 to y1 else null
        }
        val dir = args.str("direction") ?: return null
        if (dir != "left" && dir != "right") return null
        val dist = minOf(650, (num(args, "amount") ?: 3) * 100)
        if (dist < min) return null
        val cx = num(args, "x") ?: 500; val cy = num(args, "y") ?: 500
        val dx = if (dir == "left") dist else -dist
        return max(50, min(949, (cx - dx / 2.0).roundToInt())) to cy
    }

    private fun key(args: JsonObject): Int? = args.str("key")?.let(PressKeys::resolve)

    private fun label(e: UiElement) = e.name.trim().ifEmpty { e.resourceId ?: e.ref }

    private fun center(e: UiElement): Pair<Int, Int>? =
        if (e.bounds.size != 4) null else (e.bounds[0] + e.bounds[2]) / 2 to (e.bounds[1] + e.bounds[3]) / 2

    private fun contains(e: UiElement, x: Int, y: Int) =
        e.bounds.size == 4 && x in e.bounds[0]..e.bounds[2] && y in e.bounds[1]..e.bounds[3]

    private fun inside(child: UiElement, parent: UiElement): Boolean {
        val c = child.bounds; val p = parent.bounds
        return c.size == 4 && p.size == 4 && c[0] >= p[0] && c[1] >= p[1] && c[2] <= p[2] && c[3] <= p[3]
    }

    private fun height(e: UiElement) = if (e.bounds.size != 4) 0 else e.bounds[3] - e.bounds[1]

    private fun width(e: UiElement) = if (e.bounds.size != 4) 0 else e.bounds[2] - e.bounds[0]

    private fun area(e: UiElement): Long =
        if (e.bounds.size != 4) Long.MAX_VALUE else (e.bounds[2] - e.bounds[0]).toLong() * (e.bounds[3] - e.bounds[1])

    
    private fun num(o: JsonObject, k: String): Int? {
        fun d(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
        val v = o[k]
        if (v is JsonArray && v.size == 2) {
            val a = d(v[0]); val b = d(v[1])
            if (a != null && b != null) return ((a + b) / 2).roundToInt()
        }
        return d(v)?.roundToInt()
    }

    private fun bool(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() == "true"
}
