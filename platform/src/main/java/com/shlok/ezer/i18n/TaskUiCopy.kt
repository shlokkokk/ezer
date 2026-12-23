package com.shlok.ezer.i18n

import android.content.Context
import android.content.res.Configuration
import com.shlok.ezer.platform.R
import com.shlok.ezer.core.agent.AttachedPage
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.core.cap.root.ROOT_CONFIRM_APP
import com.shlok.ezer.core.miniapp.PageValues
import com.shlok.ezer.core.model.takeWhole
import com.shlok.ezer.core.model.usage.TaskCost
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.user.UserScreenMessage
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** Shared task/run formatting and recommendation seed copy used across `task` and `chat`. */
object TaskUiCopy {
    fun plainGoal(raw: String, screenFallback: () -> String = { tr(R.string.screen_tag) }): String {
        val text = QuoteMessage.words(AttachedPage.words(PageValues.plain(raw)))
        val p = UserScreenMessage.parse(text)
        return if (!p.hasScreen) text else p.words.ifEmpty { screenFallback() }
    }

    fun recommendationSeeds(): List<Pair<String, String>> = listOf(
        tr(R.string.chat_example_alarms_title) to tr(R.string.chat_example_alarms),
        tr(R.string.chat_example_schedule_title) to tr(R.string.chat_example_schedule),
    )

    fun retiredRecommendationSeeds(context: Context): List<Pair<String, String>> {
        val ids = listOf(
            R.string.chat_example_pdf_title to R.string.chat_example_pdf,
            R.string.chat_example_github_star_title to R.string.chat_example_github_star,
            R.string.chat_example_follow_title to R.string.chat_example_follow,
            R.string.chat_example_group_summary_title to R.string.chat_example_group_summary,
        )
        return AppLanguage.entries.mapNotNull { it.tag }.flatMap { tag ->
            val config = Configuration(context.resources.configuration)
            config.setLocale(Locale.forLanguageTag(tag))
            val res = context.createConfigurationContext(config).resources
            ids.mapNotNull { (t, p) -> runCatching { res.getString(t) to res.getString(p) }.getOrNull() }
        }.distinct()
    }

    fun effectLabel(effect: String?): String = when (effect) {
        "changed", "done", "place_changed" -> tr(R.string.result_effective)
        "small_change" -> tr(R.string.effect_small_change)
        "unchanged", "no_effect" -> tr(R.string.result_unchanged)
        "completed" -> tr(R.string.result_completed)
        null, "" -> ""
        else -> declinedLabel(effect) ?: tr(R.string.step_failed)
    }

    fun declinedLabel(code: String?): String? = when (code) {
        "quote_not_from_user", "content_not_from_user" -> tr(R.string.step_declined_not_said)
        "inference_not_requested" -> tr(R.string.step_declined_not_requested)
        "sensitive" -> tr(R.string.step_declined_sensitive)
        "edit_not_requested" -> tr(R.string.step_declined_not_asked)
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
        val result = tr(R.string.chat_task_cost_estimate, amount)
        return if (estimate.partial) tr(R.string.chat_task_cost_partial, result) else result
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
    val NOTE: String get() = tr(R.string.confirm_note)

    fun actionLabel(action: IrrevAction): String = when (action) {
        IrrevAction.send -> tr(R.string.chat_send)
        IrrevAction.pay -> tr(R.string.confirm_pay)
        IrrevAction.delete -> tr(R.string.confirm_delete)
        IrrevAction.order -> tr(R.string.confirm_order)
        IrrevAction.submit -> tr(R.string.confirm_submit)
        IrrevAction.other -> tr(R.string.confirm_other)
    }

    private fun root(r: ConfirmationRequest) = r.app == ROOT_CONFIRM_APP

    fun title(r: ConfirmationRequest) = tr(R.string.confirm_title, if (root(r)) tr(R.string.confirm_root) else actionLabel(r.action))

    fun body(r: ConfirmationRequest, appName: String): String = fields(r, appName, CONTENT_MAX).joinToString(" · ")

    fun detail(r: ConfirmationRequest, appName: String): String = fields(r, appName, if (root(r)) Int.MAX_VALUE else DETAIL_MAX).joinToString("\n")

    private fun fields(r: ConfirmationRequest, appName: String, contentMax: Int): List<String> {
        val content = plain(r.content).let { if (it.length > contentMax) it.takeWhole(contentMax) + "…" else it }
        return listOfNotNull(
            tr(R.string.confirm_in_app, if (root(r)) tr(R.string.confirm_root_where) else plain(appName)),
            plain(r.target).takeIf { it.isNotEmpty() }?.let { tr(R.string.confirm_target, it) },
            content.takeIf { it.isNotEmpty() }?.let { tr(R.string.confirm_content, it) },
            r.amount?.let(::plain)?.takeIf { it.isNotEmpty() }?.let { tr(R.string.payment_amount, it) },
        )
    }

    private val INVISIBLE = Regex("[\\u061C\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")
    private val SPACES = Regex("[\\s\\u2028\\u2029\\u0085\\u00A0\\u3000]+")

    private fun plain(s: String) = s.replace(INVISIBLE, "").replace(SPACES, " ")
        .filterNot { Character.isISOControl(it) }
        .replace('·', '/').replace(':', '∶')
        .trim()
}
