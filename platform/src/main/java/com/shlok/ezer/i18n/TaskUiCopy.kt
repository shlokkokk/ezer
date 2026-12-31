package com.shlok.ezer.i18n

import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.engine.root.ROOT_CONFIRM_APP
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.model.usage.TaskCost
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency

/** Shared task/run formatting and recommendation seed copy used across `task` and `chat`. */
object TaskUiCopy {
    fun plainGoal(raw: String, screenFallback: () -> String = { S.platform.screenTag }): String {
        val text = QuoteMessage.words(AttachedPage.words(PageValues.plain(raw)))
        val p = UserScreenMessage.parse(text)
        return if (!p.hasScreen) text else p.words.ifEmpty { screenFallback() }
    }

    fun recommendationSeeds(): List<Pair<String, String>> = listOf(
        S.platform.chatExampleAlarmsTitle to S.platform.chatExampleAlarms,
        S.platform.chatExampleScheduleTitle to S.platform.chatExampleSchedule,
    )

    /** Example tasks of older versions, to find the copies nobody changed. They were always saved in English. */
    val RETIRED_SEEDS: List<Pair<String, String>> = listOf(
        "Summarize a PDF" to "Summarize the PDF you send into a short digest.",
        "Star a GitHub project" to "Open https://github.com/shlokkokk/Ezer and star the project.",
        "Follow a creator" to "Open X, search for NASA (@NASA), and follow the account.",
        "Summarize a group chat" to "Open WhatsApp and summarize today's unread messages, highlighting anything that needs my reply.",
    )

    fun effectLabel(effect: String?): String = when (effect) {
        "changed", "done", "place_changed" -> S.platform.resultEffective
        "small_change" -> S.platform.effectSmallChange
        "unchanged", "no_effect" -> S.platform.resultUnchanged
        "completed" -> S.platform.resultCompleted
        null, "" -> ""
        else -> declinedLabel(effect) ?: S.platform.stepFailed
    }

    fun declinedLabel(code: String?): String? = when (code) {
        "quote_not_from_user", "content_not_from_user" -> S.platform.stepDeclinedNotSaid
        "inference_not_requested" -> S.platform.stepDeclinedNotRequested
        "sensitive" -> S.platform.stepDeclinedSensitive
        "edit_not_requested" -> S.platform.stepDeclinedNotAsked
        else -> null
    }

    fun costEstimate(estimate: TaskCost): String? {
        val min = estimate.min?.toBigDecimalOrNull() ?: return null
        val max = estimate.max?.toBigDecimalOrNull() ?: return null
        val formatter = NumberFormat.getCurrencyInstance(uiLocale()).apply {
            currency = Currency.getInstance(estimate.currency)
            minimumFractionDigits = 2
            maximumFractionDigits = 2
            roundingMode = RoundingMode.HALF_UP
        }
        val lower = formatter.format(min)
        val upper = formatter.format(max)
        val amount = if (lower == upper) lower else "$lower–$upper"
        val result = S.platform.chatTaskCostEstimate(amount = amount)
        return if (estimate.partial) S.platform.chatTaskCostPartial(result = result) else result
    }

    val LOCKED_GATE_REASON = GateReason("waiting_unlock")

    private val fillMarker = Regex("\\{\\{([^{}\\r\\n]{1,40})\\}\\}")

    fun promptPreview(prompt: String): String {
        val flat = fillMarker.replace(prompt) { "[${it.groupValues[1]}]" }.replace(Regex("\\s+"), " ").trim()
        val max = 60
        if (flat.codePointCount(0, flat.length) <= max) return flat
        var end = 0
        var taken = 0
        while (end < flat.length && taken < max) {
            end += Character.charCount(flat.codePointAt(end))
            taken++
        }
        return flat.substring(0, end) + "…"
    }
}

object ConfirmationUiCopy {
    const val CONTENT_MAX = 60
    const val DETAIL_MAX = 200
    val NOTE: String get() = S.platform.confirmNote

    fun actionLabel(action: IrrevAction): String = when (action) {
        IrrevAction.send -> S.platform.chatSend
        IrrevAction.pay -> S.platform.confirmPay
        IrrevAction.delete -> S.platform.confirmDelete
        IrrevAction.order -> S.platform.confirmOrder
        IrrevAction.submit -> S.platform.confirmSubmit
        IrrevAction.other -> S.platform.confirmOther
    }

    private fun root(r: ConfirmationRequest) = r.app == ROOT_CONFIRM_APP

    /** Ezer does it itself, without an app on a screen: there is no app to name, and nothing else shows what is cut off. */
    private fun own(r: ConfirmationRequest) = r.app.startsWith("ezer:")

    fun title(r: ConfirmationRequest) = S.platform.confirmTitle(action = if (root(r)) S.platform.confirmRoot else actionLabel(r.action))

    fun body(r: ConfirmationRequest, appName: String): String = fields(r, appName, CONTENT_MAX).joinToString(" · ")

    fun detail(r: ConfirmationRequest, appName: String): String = if (r.people.isNotEmpty()) list(r, appName) else fields(r, appName, if (root(r) || own(r)) Int.MAX_VALUE else DETAIL_MAX).joinToString("\n")

    /** Every message of the list, whole: a yes counts for all of them. */
    private fun list(r: ConfirmationRequest, appName: String) =
        (listOfNotNull(if (own(r)) null else S.platform.confirmInApp(app = plain(appName))) + r.people.map { "${plain(it.to)}: ${plain(it.text)}" }).joinToString("\n")

    private fun fields(r: ConfirmationRequest, appName: String, contentMax: Int): List<String> {
        val said = if (r.people.isEmpty()) r.content else r.people.joinToString(", ") { it.to }
        val content = plain(said).let { if (it.length > contentMax) it.takeWhole(contentMax) + "…" else it }
        return listOfNotNull(
            if (own(r)) null else S.platform.confirmInApp(app = if (root(r)) S.platform.confirmRootWhere else plain(appName)),
            plain(r.target).takeIf { it.isNotEmpty() }?.let {
                if (r.action == IrrevAction.send) S.platform.confirmTarget(target = it) else S.platform.confirmAbout(target = it)
            },
            content.takeIf { it.isNotEmpty() }?.let { if (r.people.isEmpty()) S.platform.confirmContent(content = it) else S.platform.confirmPeople(count = r.people.size, names = it) },
            r.amount?.let(::plain)?.takeIf { it.isNotEmpty() }?.let { S.platform.paymentAmount(amount = it) },
        )
    }

    private val INVISIBLE = Regex("[\\u061C\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")
    private val SPACES = Regex("[\\s\\u2028\\u2029\\u0085\\u00A0\\u3000]+")

    private fun plain(s: String) = s.replace(INVISIBLE, "").replace(SPACES, " ")
        .filterNot { Character.isISOControl(it) }
        .replace('·', '/').replace(':', '∶')
        .trim()
}
