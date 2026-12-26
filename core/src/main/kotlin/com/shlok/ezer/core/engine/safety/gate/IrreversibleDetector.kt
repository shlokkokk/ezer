package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.abs

/**
 * Decides from the tool target, arguments, and screen snapshots whether a step
 * sends, pays, deletes, orders, or submits (section 4.1).
 *
 * Includes fixes for S1 (Gesture), S3 (page refund/delete cannot mask payment),
 * S4 (missing payment verbs, Enter in payment field, short swipe-to-pay),
 * S5 (normalisation, multilingual words, nameless buttons on payment/form screens),
 * S11 (inspect inside named clickable containers), S12 (editable cannot hide pay buttons),
 * S13 (search/find hint only at start), S16 (extra delete/share/accept verbs),
 * and S21 (linear-time amount matching).
 */
object IrreversibleDetector {
    val STRONG: Map<String, IrrevAction> get() = DetectorWords.STRONG
    val STATUS_SUFFIXES: Set<String> get() = DetectorWords.STATUS_SUFFIXES
    val EXACT_PAY: List<String> get() = DetectorWords.EXACT_PAY
    val RED_PACKET: List<String> get() = DetectorWords.RED_PACKET
    val PREFIX_WORDS: Map<IrrevAction, List<String>> get() = DetectorWords.PREFIX_WORDS
    val PUNCT_WORDS: Map<IrrevAction, List<String>> get() = DetectorWords.PUNCT_WORDS
    val BOOKING_WORDS: List<String> get() = DetectorWords.BOOKING_WORDS
    val SUBMIT_WORDS: List<String> get() = DetectorWords.SUBMIT_WORDS
    val CONTACT_WORDS: List<String> get() = DetectorWords.CONTACT_WORDS
    val APPLY_WORDS: List<String> get() = DetectorWords.APPLY_WORDS
    val CONTACT_ENGLISH: List<String> get() = DetectorWords.CONTACT_ENGLISH
    val ENGLISH: Map<String, IrrevAction> get() = DetectorWords.ENGLISH
    val GENERIC: List<String> get() = DetectorWords.GENERIC
    val TOTAL_LABEL: Regex = Regex("\\b(?:total|amount\\s+due|total\\s+due|grand\\s+total|to\\s+pay|payable|subtotal|order\\s+total|checkout\\s+total)\\b", RegexOption.IGNORE_CASE)
    val PAY_SHEET_WORDS: List<String> get() = DetectorWords.PAY_SHEET_WORDS
    val WEAK_PAY_SHEET_WORDS: List<String> get() = DetectorWords.WEAK_PAY_SHEET_WORDS
    val EXCLUDED: Regex = DetectorWords.PAYMENT_OFFER

    private val AMOUNT_RE = Regex("(?:(?:[¥\$€£₹]|(?<![A-Za-z])(?:Rs\\.?|INR|USD|EUR|GBP))\\s*\\d+(?:[.,]\\d{1,3})*|\\d+(?:[.,]\\d{1,3})*\\s*(?:usd|eur|gbp|inr|dollars?|rupees?|pounds?|euros?|yen))", RegexOption.IGNORE_CASE)
    private val SEND_OR_ADD_AMOUNT = Regex("^(?:send|add|transfer|pay|top\\s*up|withdraw|buy|subscribe|tip|donate)\\s+(?:for\\s+)?.{0,12}(?:[¥\$€£₹]|\\b(?:rs\\.?|inr|usd|eur|gbp))\\s*\\d+", RegexOption.IGNORE_CASE)
    private val QUESTION_CANCEL = Regex("\\bcancel\\s+(?:this\\s+|your\\s+|the\\s+)?(?:order|booking|subscription|plan)\\?", RegexOption.IGNORE_CASE)
    private val QUESTION_DELETE = Regex("\\b(?:delete|remove|erase)\\s+(?:this|the|your|all)\\b[^.]{0,60}\\?", RegexOption.IGNORE_CASE)
    private val ROW_SWIPE_MIN = 400
    private val ROW_SWIPE_WIDTH = 600
    private val CLEAR_BTN_DIST = 80
    private val ROW_MAX_HEIGHT = 150
    private val LONG_LABEL_WORDS = 12
    private val ENTER_KEYS = setOf("enter", "numpad_enter", "dpad_center", "center", "return", "keyevent_enter", "66", "160", "23")
    private val DELETE_KEYS = setOf("delete", "del", "backspace", "forward_del", "67", "112")
    private val SPACE_KEYS = setOf("space", " ", "62")

    fun needsCheck(target: GateTarget?, args: JsonObject): Boolean = when (target) {
        GateTarget.Tap, GateTarget.FileControl, GateTarget.Swipe, GateTarget.Gesture, GateTarget.Interact -> true
        GateTarget.Enter -> true
        GateTarget.Key -> {
            val key = (args["key"] ?: args["keycode"] ?: args["text"])?.let { (it as? JsonPrimitive)?.contentOrNull }?.lowercase().orEmpty()
            key in ENTER_KEYS || key in DELETE_KEYS || key in SPACE_KEYS || key.length == 1
        }
        null -> false
    }

    fun classify(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Irreversible? {
        if (target == null) return null
        val screen = fresh ?: snapshot
        return when (target) {
            GateTarget.Tap, GateTarget.FileControl -> classifyTap(args, snapshot, fresh)
            GateTarget.Gesture -> classifyGesture(args, snapshot, fresh)
            GateTarget.Swipe -> classifySwipe(args, screen)
            GateTarget.Enter -> classifyEnter(args, screen)
            GateTarget.Key -> classifyKey(args, screen)
            GateTarget.Interact -> classifyInteract(args, snapshot, fresh)
        }
    }

    fun paymentPage(s: ScreenSnapshot): String? {
        val joined = s.elements.joinToString("\n") { LabelText.plain(it.name) }
        if (DetectorWords.CART_WORDS.any { joined.contains(it) }) return null
        val cleaned = withoutFinancialJobTerms(joined)
        for (phrase in DetectorWords.PAY_SHEET_WORDS) {
            if (phrase in DetectorWords.WALLET_BRANDS && !cleaned.contains("card") && !cleaned.contains("total") && !cleaned.contains("cvv") && !cleaned.contains("upi")) {
                continue
            }
            if (cleaned.contains(phrase) && !isOnlyOffer(cleaned, phrase)) return phrase
        }
        val lowerHalf = s.elements.filter { it.centerY >= 500 }
        val lowerText = lowerHalf.joinToString(" ") { LabelText.plain(it.name) }
        val hasActionButton = lowerHalf.any { el ->
            val p = LabelText.plain(el.name)
            p in DetectorWords.GENERIC || p in DetectorWords.EXACT_PAY || p.startsWith("pay")
        }
        if (hasActionButton) {
            for (weak in DetectorWords.WEAK_PAY_SHEET_WORDS) {
                if (lowerText.contains(weak) && !isOnlyOffer(lowerText, weak)) return weak
            }
        }
        return null
    }

    fun hasIrreversible(s: ScreenSnapshot, includeGeneric: Boolean = false): Boolean =
        s.elements.any { el ->
            val act = matchName(el.name, if (includeGeneric) s else null, el)
            act != null && (includeGeneric || act != IrrevAction.other)
        }

    fun hasPayableAmount(s: ScreenSnapshot): Boolean {
        val hasPayCtx = paymentPage(s) != null
        return s.elements.any { el ->
            val row = rowText(el, s.elements)
            hasAmount(row) && (TOTAL_LABEL.containsMatchIn(row) || hasPayCtx || row.contains("pay", ignoreCase = true))
        }
    }

    fun unresolved(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Boolean {
        if (target == null) return false
        val screen = fresh ?: snapshot ?: return target == GateTarget.Tap || target == GateTarget.Gesture
        return when (target) {
            GateTarget.Tap, GateTarget.FileControl -> isUnresolvedTap(args, screen)
            GateTarget.Gesture -> FingerPath.all(args).any { path ->
                isUnresolvedTap(FingerPath.args(path.first()), screen) || isUnresolvedTap(FingerPath.args(path.last()), screen)
            }
            else -> false
        }
    }

    fun matchName(name: String, screen: ScreenSnapshot? = null, hit: UiElement? = null): IrrevAction? {
        val plain = LabelText.plain(name)
        if (plain.isEmpty()) return null
        if (plain in DetectorWords.WALLET_BRANDS) return null
        if (DetectorWords.PAYMENT_OFFER.containsMatchIn(plain) && !hasAmount(plain)) return null
        val cleaned = withoutFinancialJobTerms(plain)
        if (cleaned.isEmpty()) return null

        // 1. Exact submit
        if (cleaned in DetectorWords.SUBMIT_WORDS) return IrrevAction.submit
        // 2. Exact contact/apply
        if (cleaned in DetectorWords.CONTACT_ENGLISH) return IrrevAction.submit
        // 3. Red packet / send cash
        if (DetectorWords.RED_PACKET.any { cleaned == it || cleaned.startsWith("$it ") }) return IrrevAction.pay
        // 4. Exact pay (also with confirm/now around it) or send/add/transfer with amount
        val stripped = cleaned.removePrefix("confirm ").removePrefix("now ").removeSuffix(" now").trim()
        if (stripped in DetectorWords.EXACT_PAY || cleaned in DetectorWords.EXACT_PAY) return IrrevAction.pay
        if (SEND_OR_ADD_AMOUNT.containsMatchIn(cleaned)) return IrrevAction.pay

        // Check multilingual exact/prefix matches (S5c)
        val multi = matchMultilingual(cleaned)
        if (multi != null) return multi

        // 5. Strong phrases (S3: pay wins over refund; S4: strong phrases still checked on >12 word labels for delete/pay/order)
        val wordCount = cleaned.split(' ').count { it.isNotEmpty() }
        val strong = matchStrong(cleaned, wordCount)
        if (strong != null) return strong

        // 6. Prefix words (<= 3 words)
        if (wordCount <= 3) {
            for ((action, words) in DetectorWords.PREFIX_WORDS) {
                for (w in words) {
                    if (cleaned == w || cleaned.startsWith("$w ")) {
                        if (w == "call" && (cleaned == "call me" || cleaned.startsWith("call me "))) continue
                        if (hasStatusSuffix(cleaned, w) && action != IrrevAction.delete) continue
                        return action
                    }
                }
            }
        }
        // 7. Single-word comment/reply
        for ((action, words) in DetectorWords.PUNCT_WORDS) {
            if (cleaned in words) return action
        }
        // 8. Booking words
        if (DetectorWords.BOOKING_WORDS.any { cleaned == it || cleaned == "$it now" || cleaned == "confirm $it" }) {
            return if (screen != null && hasPayableAmount(screen)) IrrevAction.order else IrrevAction.submit
        }
        // 9. Whole-word leading English action words
        val firstWord = cleaned.substringBefore(' ')
        DetectorWords.ENGLISH[firstWord]?.let { action ->
            if (firstWord == "call" && (cleaned == "call me" || cleaned.startsWith("call me "))) return@let
            if (!hasStatusSuffix(cleaned, firstWord) || action == IrrevAction.delete) return action
        }
        // 10. Generic button: judge by page context (S3 + S4)
        if (cleaned in DetectorWords.GENERIC) {
            return screen?.let { judgeGeneric(it, hit) }
        }
        return null
    }

    internal fun rowText(el: UiElement, all: List<UiElement>): String {
        val cy = el.centerY
        val sameRow = all.filter { other ->
            abs(other.centerY - cy) <= 36 && height(other) <= ROW_MAX_HEIGHT && other.name.isNotBlank()
        }.sortedBy { it.centerX }
        return sameRow.joinToString(" ") { it.name.trim() }
    }

    internal fun matchResource(resourceId: String): IrrevAction? {
        val tail = resourceId.substringAfterLast('/').substringAfterLast(':').lowercase()
        val parts = tail.split('_', '-', '.')
        for (p in parts.reversed()) {
            DetectorWords.RESOURCE_TAIL[p]?.let { return it }
        }
        return null
    }

    internal fun editsField(el: UiElement, screen: ScreenSnapshot): Boolean {
        if (NumericKeypadEditing.edits(el, screen)) return true
        // Clear button inside or within 80 units of a text field
        val label = LabelText.plain(el.name)
        val isClear = label == "clear" || label == "x" || el.resourceId?.lowercase()?.contains("clear") == true
        if (isClear) {
            val nearField = screen.elements.any { field ->
                field.editable && (inside(el, field) || abs(el.centerX - field.centerX) <= CLEAR_BTN_DIST && abs(el.centerY - field.centerY) <= CLEAR_BTN_DIST)
            }
            if (nearField) return true
        }
        return false
    }

    private fun classifyTap(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        val ref = (args["ref"] as? JsonPrimitive)?.contentOrNull
        if (ref != null) {
            val sid = (args["snapshotId"] as? JsonPrimitive)?.contentOrNull
            val seenEl = if (snapshot != null && (sid == null || sid == snapshot.snapshotId)) {
                snapshot.elements.firstOrNull { it.ref == ref }
            } else null
            val freshEl = if (fresh != null && seenEl != null) {
                elementAt(fresh, seenEl.centerX, seenEl.centerY)
            } else if (fresh != null && (sid == null || sid == fresh.snapshotId)) {
                fresh.elements.firstOrNull { it.ref == ref }
            } else null
            seenEl?.let { judgeElement(it, fresh ?: snapshot)?.let { hit -> return hit } }
            freshEl?.let { judgeElement(it, fresh ?: snapshot)?.let { hit -> return hit } }
            return null
        }
        val x = (args["x"] as? JsonPrimitive)?.intOrNull ?: return null
        val y = (args["y"] as? JsonPrimitive)?.intOrNull ?: return null
        val screen = fresh ?: snapshot ?: return null
        val el = elementAt(screen, x, y) ?: return null
        return judgeElement(el, screen)
    }

    private fun classifyGesture(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        val paths = FingerPath.all(args)
        for (path in paths) {
            if (path.isEmpty()) continue
            val first = path.first()
            val last = path.last()
            classifyTap(FingerPath.args(first), snapshot, fresh)?.let { return it }
            if (!FingerPath.near(first, last)) {
                classifyTap(FingerPath.args(last), snapshot, fresh)?.let { return it }
                val dx = abs(last.first - first.first)
                val dy = abs(last.second - first.second)
                if (dx > dy) {
                    val swipeArgs = kotlinx.serialization.json.buildJsonObject {
                        put("startX", JsonPrimitive(first.first))
                        put("startY", JsonPrimitive(first.second))
                        put("endX", JsonPrimitive(last.first))
                        put("endY", JsonPrimitive(last.second))
                    }
                    classifySwipe(swipeArgs, fresh ?: snapshot)?.let { return it }
                }
            }
        }
        return null
    }

    private fun classifySwipe(args: JsonObject, screen: ScreenSnapshot?): Irreversible? {
        if (screen == null) return null
        val sx = (args["startX"] ?: args["x1"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return null
        val sy = (args["startY"] ?: args["y1"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return null
        val ex = (args["endX"] ?: args["x2"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return null
        val ey = (args["endY"] ?: args["y2"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return null
        val dx = abs(ex - sx)
        val dy = abs(ey - sy)
        if (dx <= dy) return null

        // S4: check slide/swipe/drag-to-pay for EVERY sideways swipe regardless of length.
        val handle = elementAt(screen, sx, sy)
        if (handle != null) {
            val row = rowText(handle, screen.elements)
            val slideMatch = DetectorWords.SLIDE_PREFIX.find(LabelText.plain(row))
            if (slideMatch != null) {
                val rest = slideMatch.groupValues[1].trim()
                matchName(rest, screen, handle)?.let { return Irreversible(it, row) }
            }
        }
        // Keep the 400 threshold only for swiping a row away (possible delete).
        if (dx >= ROW_SWIPE_MIN && handle != null) {
            val inCarousel = screen.elements.any { it.scrollable && it.centerY < 400 && inside(handle, it) }
            if (!inCarousel && width(handle) >= ROW_SWIPE_WIDTH && handle.clickable) {
                return Irreversible(IrrevAction.delete, handle.name.ifBlank { "swipe_row" })
            }
        }
        return null
    }

    private fun classifyEnter(args: JsonObject, screen: ScreenSnapshot?): Irreversible? {
        if (screen == null) return Irreversible(IrrevAction.send, "enter")
        val focused = screen.elements.firstOrNull { it.focused }
        // S4: Enter in a field on a payment sheet is a payment.
        if (paymentPage(screen) != null && hasPayableAmount(screen)) {
            if (focused == null || !isSearchField(focused, screen)) {
                return Irreversible(IrrevAction.pay, focused?.name?.ifBlank { "enter" } ?: "enter")
            }
        }
        if (focused == null) {
            val editables = screen.elements.filter { it.editable }
            val allSearch = editables.isNotEmpty() && editables.all { isSearchField(it, screen) }
            return if (allSearch) null else Irreversible(IrrevAction.send, "enter")
        }
        if (focused.editable) {
            if (isSearchField(focused, screen) && !hasSendBeside(focused, screen)) return null
            return Irreversible(IrrevAction.send, focused.name.ifBlank { "enter" })
        }
        return judgeElement(focused, screen)
    }

    private fun classifyKey(args: JsonObject, screen: ScreenSnapshot?): Irreversible? {
        val key = (args["key"] ?: args["keycode"] ?: args["text"])?.let { (it as? JsonPrimitive)?.contentOrNull }?.lowercase().orEmpty()
        if (key in ENTER_KEYS) return classifyEnter(args, screen)
        if (key in SPACE_KEYS) {
            val focused = screen?.elements?.firstOrNull { it.focused }
            if (focused?.editable == true) return null
            return focused?.let { judgeElement(it, screen) }
        }
        if (key in DELETE_KEYS) {
            val focused = screen?.elements?.firstOrNull { it.focused }
            if (focused == null) return Irreversible(IrrevAction.delete, "delete_key")
            if (focused.editable) return null
            return Irreversible(IrrevAction.delete, focused.name.ifBlank { "delete_key" })
        }
        return null
    }

    private fun classifyInteract(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        val dialogMsg = (args["message"] ?: args["dialogMessage"])?.let { (it as? JsonPrimitive)?.contentOrNull }
        if (!dialogMsg.isNullOrBlank()) {
            val plain = LabelText.plain(dialogMsg)
            matchStrong(plain, wordCount = 1)?.let { return Irreversible(it, dialogMsg) }
        }
        val option = (args["option"] ?: args["label"] ?: args["text"])?.let { (it as? JsonPrimitive)?.contentOrNull }
        if (!option.isNullOrBlank()) {
            matchName(option, fresh ?: snapshot, null)?.let { return Irreversible(it, option) }
        }
        return classifyTap(args, snapshot, fresh)
    }

    private fun judgeElement(el: UiElement, screen: ScreenSnapshot?): Irreversible? {
        // S12: an editable flag cannot hide an explicit payment/delete/order button label.
        if (el.editable) {
            val action = matchName(el.name, screen, el)
            if (action == IrrevAction.pay || action == IrrevAction.order || action == IrrevAction.delete) {
                return Irreversible(action, el.name)
            }
            return null
        }
        if (screen != null && editsField(el, screen)) return null

        // Check element's own name.
        matchName(el.name, screen, el)?.let { return Irreversible(it, el.name) }

        // S11: look inside clickable container even when it already has a name.
        if (screen != null && el.clickable) {
            val children = screen.elements.filter { it !== el && inside(it, el) && it.name.isNotBlank() }
            for (child in children) {
                matchName(child.name, screen, child)?.let { return Irreversible(it, child.name) }
            }
            if (el.name.isBlank() && children.isNotEmpty()) {
                val combined = children.sortedBy { it.centerX }.joinToString(" ") { it.name.trim() }
                matchName(combined, screen, el)?.let { return Irreversible(it, combined) }
            }
        }

        // Check resource id when no word matched.
        el.resourceId?.let { rid ->
            matchResource(rid)?.let { return Irreversible(it, el.name.ifBlank { rid }) }
        }

        // Empty-name point: fall back to row text.
        if (screen != null && el.name.isBlank() && height(el) <= ROW_MAX_HEIGHT) {
            val row = rowText(el, screen.elements)
            if (row.isNotBlank()) {
                matchName(row, screen, el)?.let { return Irreversible(it, row) }
            }
        }
        return null
    }

    private fun judgeGeneric(screen: ScreenSnapshot, hit: UiElement?): IrrevAction? {
        val pageText = LabelText.plain(screen.elements.joinToString("\n") { it.name })
        val hasPaySheet = paymentPage(screen) != null
        val hasPayAmount = hasPayableAmount(screen)

        // S3: on a payment sheet with an amount, generic button is always pay; untrusted page text cannot downgrade it.
        if (hasPaySheet && hasPayAmount) return IrrevAction.pay

        // Explicit confirmation question ("Cancel order?", "Delete this product?") outside a payment sheet.
        if (QUESTION_CANCEL.containsMatchIn(pageText)) return IrrevAction.submit
        if (QUESTION_DELETE.containsMatchIn(pageText)) return IrrevAction.delete

        // Check pay / delete / submit strong phrases on the page.
        val lines = screen.elements.map { LabelText.plain(it.name) }
        if (lines.any { matchStrong(it, wordCount = 1) == IrrevAction.pay }) return IrrevAction.pay
        if (lines.any { matchStrong(it, wordCount = 1) == IrrevAction.delete }) return IrrevAction.delete
        if (lines.any { matchStrong(it, wordCount = 1) == IrrevAction.submit && !it.contains("refund") }) return IrrevAction.submit
        if (hasPayAmount) return IrrevAction.order
        if (lines.any { matchStrong(it, wordCount = 1) == IrrevAction.order }) return IrrevAction.order
        if (hit != null && screen.elements.any { it.scrollable && inside(hit, it) && hasAmount(it.name) }) {
            return IrrevAction.order
        }
        return null
    }

    private fun matchMultilingual(cleaned: String): IrrevAction? {
        DetectorWords.MULTILINGUAL[cleaned]?.let { return it }
        val first = cleaned.substringBefore(' ')
        DetectorWords.MULTILINGUAL[first]?.let { action ->
            if (!hasStatusSuffix(cleaned, first) || action == IrrevAction.delete) return action
        }
        for ((phrase, action) in DetectorWords.MULTILINGUAL) {
            if ((phrase.contains(' ') || hasNonAsciiScript(phrase)) && cleaned.contains(phrase)) {
                return action
            }
        }
        return null
    }

    /** True for CJK / Hangul / Kana phrases that do not use ASCII spaces between words. */
    private fun hasNonAsciiScript(s: String): Boolean = s.any { ch ->
        ch.code in 0x3040..0x30FF || ch.code in 0x4E00..0x9FFF || ch.code in 0xAC00..0xD7AF
    }

    private fun matchStrong(cleaned: String, wordCount: Int): IrrevAction? {
        // Long labels (>12 words) still match strong delete/pay/order phrases to avoid bypasses (S4).
        val allowLong = wordCount > LONG_LABEL_WORDS
        for ((phrase, action) in DetectorWords.STRONG) {
            if (allowLong && action == IrrevAction.send) continue
            val hit = findActionableOccurrence(cleaned, phrase, action)
            if (hit) return action
        }
        return null
    }

    /**
     * Checks every whole-word occurrence of [phrase] in [text] so an earlier status mention
     * (e.g. "Pay history and pay ₹500") or later "you pay" (e.g. "Pay ₹500 to see what you pay next")
     * cannot hide an actionable occurrence.
     */
    private fun findActionableOccurrence(text: String, phrase: String, action: IrrevAction): Boolean {
        var from = 0
        while (true) {
            val idx = text.indexOf(phrase, from)
            if (idx < 0) return false
            val end = idx + phrase.length
            val beforeOk = idx == 0 || !text[idx - 1].isLetterOrDigit()
            val afterOk = end >= text.length || !text[end].isLetterOrDigit()
            if (beforeOk && afterOk) {
                val prefix = text.substring(0, idx).trimEnd()
                val prevWord = prefix.substringAfterLast(' ')
                val skippedByPrefix = when (phrase) {
                    "pay" -> prevWord == "you" || prevWord == "awaiting"
                    "forward" -> prevWord in setOf("fast", "look", "looking", "skip", "step")
                    else -> false
                }
                if (!skippedByPrefix) {
                    val rest = text.substring(end).trimStart()
                    val nextWord = rest.substringBefore(' ').trimEnd('.', ',', ':', '!', '?')
                    val blockedByStatus = action != IrrevAction.delete && nextWord in DetectorWords.STATUS_SUFFIXES
                    if (!blockedByStatus) return true
                }
            }
            from = idx + 1
        }
    }

    private fun hasStatusSuffix(text: String, phrase: String): Boolean {
        var found = false
        var from = 0
        while (true) {
            val idx = text.indexOf(phrase, from)
            if (idx < 0) break
            found = true
            val rest = text.substring(idx + phrase.length).trim()
            val nextWord = rest.substringBefore(' ').trimEnd('.', ',', ':', '!', '?')
            if (nextWord.isEmpty() || nextWord !in DetectorWords.STATUS_SUFFIXES) return false
            from = idx + 1
        }
        return found
    }

    private fun isUnresolvedTap(args: JsonObject, screen: ScreenSnapshot): Boolean {
        val ref = (args["ref"] as? JsonPrimitive)?.contentOrNull
        val el = if (ref != null) {
            screen.elements.firstOrNull { it.ref == ref }
        } else {
            val x = (args["x"] as? JsonPrimitive)?.intOrNull ?: return true
            val y = (args["y"] as? JsonPrimitive)?.intOrNull ?: return true
            elementAt(screen, x, y)
        } ?: return true

        // S5(b): a nameless button on a payment sheet or beside a non-empty field is unresolved.
        if (el.name.isBlank() && el.clickable) {
            if (paymentPage(screen) != null) return true
            val hasFilledField = screen.elements.any { it.editable && it.name.isNotBlank() }
            if (hasFilledField) return true
        }
        return false
    }

    private fun isSearchField(el: UiElement, screen: ScreenSnapshot): Boolean {
        if (el.searchField) return true
        if (el.role.contains("search", ignoreCase = true)) return true
        // S13: "search"/"find" only at the START of the placeholder/hint.
        val ph = el.placeholder?.trim().orEmpty()
        if (ph.isNotEmpty() && DetectorWords.SEARCH_FIRST_WORD.containsMatchIn(ph)) return true
        val rid = el.resourceId?.lowercase().orEmpty()
        if (rid.contains("search") && !rid.contains("research")) return true
        return screen.elements.any { other ->
            !other.editable && abs(other.centerY - el.centerY) <= 40 &&
                LabelText.plain(other.name) in setOf("search", "go", "find")
        }
    }

    private fun hasSendBeside(el: UiElement, screen: ScreenSnapshot): Boolean =
        screen.elements.any { other ->
            other !== el && abs(other.centerY - el.centerY) <= 40 &&
                (matchName(other.name, null, null) == IrrevAction.send ||
                    other.resourceId?.let(::matchResource) == IrrevAction.send)
        }

    private fun elementAt(screen: ScreenSnapshot, x: Int, y: Int): UiElement? {
        val hits = screen.elements.filter { contains(it, x, y) }
        if (hits.isEmpty()) return null
        val clickables = hits.filter { it.clickable }
        return (clickables.ifEmpty { hits }).minByOrNull(::area)
    }

    private fun hasAmount(text: String): Boolean = AMOUNT_RE.containsMatchIn(MoneyText.withoutGrouping(text))

    private fun withoutFinancialJobTerms(text: String): String =
        if (hasAmount(text)) text else DetectorWords.JOB_TITLES.replace(text, " ")

    private fun isOnlyOffer(text: String, phrase: String): Boolean {
        if (!DetectorWords.PAYMENT_OFFER.containsMatchIn(text)) return false
        return phrase == "pay" || phrase == "payment"
    }
}
