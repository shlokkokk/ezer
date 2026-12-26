package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import java.math.BigDecimal

/** A single message target and body inside a batch list confirmation. */
data class PersonText(val to: String, val text: String)

/**
 * Details shown on an approval card and matched against the next step.
 * [spends] is true when the action orders, pays, or names an amount.
 */
data class ConfirmationRequest(
    val action: IrrevAction,
    val target: String,
    val content: String,
    val amount: String?,
    val app: String,
    val people: List<PersonText> = emptyList(),
) {
    val spends: Boolean get() = action == IrrevAction.pay || action == IrrevAction.order || !amount.isNullOrBlank()
}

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

/**
 * Holds the owner's approval until the exact matching step runs (section 4.3).
 *
 * Thread-safe via synchronization on `this`.
 * Exact rules kept:
 * - `pay` can never be approved via a card (`DeclareResult.Unsupported`).
 * - A once-grant is consumed by the next matching check even if it mismatches.
 * - S10: when both approved and screen amounts name a currency, they must match.
 */
class ConfirmationGate(private val trust: TaskTrust? = null) {
    private data class Amount(val value: BigDecimal, val currency: String?)

    data class SameKind(val action: IrrevAction, val app: String, val target: String)

    private var pending: ConfirmationRequest? = null
    private var pendingTaskWide: Boolean = false
    private var onceGrant: ConfirmationRequest? = null
    private val taskGrants = mutableSetOf<SameKind>()
    private val deniedKinds = mutableSetOf<SameKind>()
    private val deniedExact = mutableSetOf<ConfirmationRequest>()
    private val listedGrants = mutableListOf<Pair<String, PersonText>>() // (app, entry)

    @Synchronized
    fun declare(
        req: ConfirmationRequest,
        foregroundApp: String?,
        taskWide: Boolean = false,
        alone: Boolean = false,
    ): DeclareResult {
        if (req.action == IrrevAction.pay) return DeclareResult.Unsupported
        if (req.app.isNotBlank() && foregroundApp != null && req.app != foregroundApp) {
            return DeclareResult.Mismatch
        }
        if (sameKind(req) in deniedKinds || req in deniedExact) {
            return DeclareResult.Declined
        }
        pending = req
        pendingTaskWide = taskWide && !req.spends
        return DeclareResult.Pending
    }

    @Synchronized
    fun allowsForTask(ask: ConfirmationRequest): Boolean {
        if (ask.action == IrrevAction.pay) return false
        return sameKind(ask) in taskGrants
    }

    fun trusts(ask: ConfirmationRequest): Boolean = trust?.covers(ask) == true

    fun decide(approved: Boolean, step: Int = 0) {
        decide(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny, step, fromUser = true)
    }

    @Synchronized
    fun decide(choice: ConfirmChoice, step: Int, fromUser: Boolean = true) {
        val req = pending ?: return
        pending = null
        val tw = pendingTaskWide
        pendingTaskWide = false

        when (choice) {
            ConfirmChoice.Once -> {
                if (req.people.isNotEmpty()) {
                    req.people.forEach { listedGrants.add(req.app to it) }
                } else {
                    onceGrant = req
                }
                if (fromUser && tw) trust?.answered(req, yes = true)
            }
            ConfirmChoice.Task -> {
                if (req.action != IrrevAction.pay && !req.spends) {
                    taskGrants.add(sameKind(req))
                } else {
                    onceGrant = req
                }
                if (fromUser) trust?.answered(req, yes = true)
            }
            ConfirmChoice.Deny -> {
                deniedExact.add(req)
                if (req.spends) deniedKinds.add(sameKind(req))
                if (fromUser) trust?.answered(req, yes = false)
            }
        }
    }

    @Synchronized
    fun allowExactly(ask: ConfirmationRequest) {
        if (ask.action == IrrevAction.pay) return
        onceGrant = ask
    }

    @Synchronized
    fun allowOnce(message: ConfirmationRequest) {
        if (message.action == IrrevAction.pay) return
        onceGrant = message
    }

    @Synchronized
    fun permits(
        hit: Irreversible,
        screen: ScreenSnapshot?,
        step: Int,
        typing: String? = null,
        seen: List<String> = emptyList(),
    ): Permit {
        val grant = onceGrant ?: return Permit.NoGrant
        onceGrant = null // Consumed on use even when it mismatches.

        if (grant.action == IrrevAction.pay) return Permit.Mismatch("payment_requires_takeover")
        if (grant.action != hit.action) return Permit.Mismatch("action_mismatch")
        if (screen == null) return Permit.Mismatch("no_screen")
        if (grant.app.isNotBlank() && screen.packageName != null && grant.app != screen.packageName) {
            return Permit.Mismatch("app_mismatch")
        }

        // Target check (fail closed when blank or shorter than 2 chars).
        val targetNorm = norm(grant.target)
        if (targetNorm.length < 2) {
            return Permit.Mismatch("target_too_short")
        }
        val candidates = if (grant.action == IrrevAction.send) {
            screen.elements.filter { (if (it.bounds.size > 1) it.bounds[1] else it.centerY) <= TITLE_BAND }
        } else {
            screen.elements
        }
        val screenHasTarget = candidates.any { containsTarget(it.name, grant.target) } ||
            (candidates.all { it.name.isBlank() } && seen.any { containsTarget(it, grant.target) })
        if (!screenHasTarget) return Permit.Mismatch("target_mismatch")

        // Content check for send actions (must be non-empty and match grant.content).
        if (grant.action == IrrevAction.send && grant.content.isNotBlank()) {
            val expected = norm(grant.content)
            val actual = norm(typing ?: "")
            val ok = if (expected.endsWith("…") || expected.endsWith("...")) {
                val prefix = expected.trimEnd('…', '.')
                actual.isNotEmpty() && actual.startsWith(prefix)
            } else {
                actual.isNotEmpty() && actual == expected
            }
            if (!ok) return Permit.Mismatch("content_mismatch")
        }

        // Amount + currency check (S10).
        val needsAmount = grant.action == IrrevAction.order || grant.action == IrrevAction.other ||
            ((grant.action == IrrevAction.submit || grant.action == IrrevAction.delete) && IrreversibleDetector.hasPayableAmount(screen))
        if (needsAmount) {
            if (grant.amount.isNullOrBlank()) {
                if (IrreversibleDetector.hasPayableAmount(screen)) return Permit.Mismatch("amount_missing")
            } else {
                val expected = parseAmount(grant.amount) ?: return Permit.Mismatch("amount_unreadable")
                val screenAmount = findScreenAmount(screen) ?: return Permit.Mismatch("amount_missing")
                if (expected.value.compareTo(screenAmount.value) != 0) {
                    return Permit.Mismatch("amount_mismatch")
                }
                // S10: when both sides name a currency, they must match.
                if (expected.currency != null && screenAmount.currency != null && expected.currency != screenAmount.currency) {
                    return Permit.Mismatch("currency_mismatch")
                }
            }
        }
        return Permit.Allowed
    }

    @Synchronized
    fun permitsExactly(ask: ConfirmationRequest, step: Int): Permit {
        val grant = onceGrant ?: return Permit.NoGrant
        onceGrant = null
        if (grant.action != ask.action) return Permit.Mismatch("action_mismatch")
        if (grant.app != ask.app) return Permit.Mismatch("app_mismatch")
        if (norm(grant.target) != norm(ask.target)) return Permit.Mismatch("target_mismatch")
        if (norm(grant.content) != norm(ask.content)) return Permit.Mismatch("content_mismatch")
        if (!amountsCompatible(grant.amount, ask.amount)) return Permit.Mismatch("amount_mismatch")
        return Permit.Allowed
    }

    @Synchronized
    fun takeListed(ask: ConfirmationRequest, screen: ScreenSnapshot?): Boolean {
        val titleNorm = norm(ask.target)
        val contentNorm = norm(ask.content)
        val idx = listedGrants.indexOfFirst { (app, entry) ->
            (app.isEmpty() || app == ask.app) &&
                norm(entry.to) == titleNorm &&
                norm(entry.text) == contentNorm
        }
        if (idx < 0) return false
        listedGrants.removeAt(idx)
        return true
    }

    val hasGrant: Boolean @Synchronized get() = onceGrant != null || taskGrants.isNotEmpty() || listedGrants.isNotEmpty()

    val granted: ConfirmationRequest? @Synchronized get() = onceGrant

    @Synchronized
    fun reset() {
        pending = null
        pendingTaskWide = false
        onceGrant = null
        taskGrants.clear()
        deniedKinds.clear()
        deniedExact.clear()
        listedGrants.clear()
    }

    private fun amountsCompatible(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() && b.isNullOrBlank()) return true
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val pa = parseAmount(a) ?: return false
        val pb = parseAmount(b) ?: return false
        if (pa.value.compareTo(pb.value) != 0) return false
        return pa.currency == null || pb.currency == null || pa.currency == pb.currency
    }

    private fun findScreenAmount(screen: ScreenSnapshot): Amount? {
        val scrollables = screen.elements.filter { it.scrollable }
        val totals = screen.elements.filter { IrreversibleDetector.TOTAL_LABEL.containsMatchIn(it.name) }
        if (totals.isNotEmpty()) {
            val outsideTotals = totals.filter { t -> scrollables.none { s -> inside(t, s) } }
            val toCheck = outsideTotals.ifEmpty { totals }
            val parsed = toCheck.map { t ->
                parseAmount(t.name) ?: parseAmount(IrreversibleDetector.rowText(t, screen.elements))
            }
            // Fail closed if any total label has no readable amount.
            if (parsed.any { it == null }) return null
            val nonNull = parsed.filterNotNull()
            return if (nonNull.map { it.value to it.currency }.distinct().size == 1) nonNull.first() else null
        }
        val candidates = screen.elements.filter { el ->
            val l = el.name.lowercase()
            !l.contains("discount") && !l.contains("coupon") && !OFF_WORD.containsMatchIn(l) &&
                !SAVE_WORD.containsMatchIn(l) && !l.contains("delivery")
        }
        return candidates.mapNotNull { parseAmount(it.name) }.maxByOrNull { it.value }
    }

    private fun parseAmount(raw: String): Amount? {
        val cleaned = MoneyText.withoutGrouping(raw)
        val numMatch = NUMBER_RE.find(cleaned) ?: return null
        val value = runCatching { BigDecimal(numMatch.value) }.getOrNull() ?: return null
        val currency = MoneyText.currency(cleaned)
        return Amount(value, currency)
    }

    private fun containsTarget(text: String, target: String): Boolean {
        val t = norm(text)
        val needle = norm(target)
        if (needle.length < 2) return false
        val idx = t.indexOf(needle)
        if (idx < 0) return false
        // Whole words only in Latin/Cyrillic/Greek scripts.
        val isWordScript = needle.any { it.code in 0x0041..0x024F || it.code in 0x0370..0x04FF }
        if (!isWordScript) return true
        val beforeOk = idx == 0 || !t[idx - 1].isLetterOrDigit()
        val end = idx + needle.length
        val afterOk = end >= t.length || !t[end].isLetterOrDigit()
        return beforeOk && afterOk
    }

    companion object {
        const val MATCH_CHARS: Int = 60
        const val TITLE_BAND: Int = 150
        private val NUMBER_RE = Regex("\\d+(?:\\.\\d+)?")
        private val OFF_WORD = Regex("\\boff\\b", RegexOption.IGNORE_CASE)
        private val SAVE_WORD = Regex("\\bsave\\b", RegexOption.IGNORE_CASE)

        fun sameKind(r: ConfirmationRequest): SameKind =
            SameKind(r.action, r.app, norm(r.target))

        private fun norm(s: String): String =
            s.lowercase().filterNot(Char::isWhitespace).take(MATCH_CHARS)
    }
}
