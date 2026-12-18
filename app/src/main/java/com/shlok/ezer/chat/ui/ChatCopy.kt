package com.shlok.ezer.chat.ui

import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.core.agent.AttachedPage
import com.shlok.ezer.R
import com.shlok.ezer.core.miniapp.PageValues
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.trPlural

object ChatCopy {
    /** Which wording of a greeting this app launch shows, when a language gives several. */
    private val turn = (System.currentTimeMillis() % 9973).toInt()

    
    fun greeting(hour: Int, turn: Int = this.turn): String = greetingVariant(
        when (hour) {
            in 5..10 -> tr(R.string.chat_greeting_morning)
            in 11..12 -> tr(R.string.chat_greeting_noon)
            in 13..17 -> tr(R.string.chat_greeting_afternoon)
            in 18..22 -> tr(R.string.chat_greeting_evening)
            else -> tr(R.string.chat_greeting_night)
        },
        turn,
    )

    /** Picks one non-blank `|`-separated greeting wording; keeps the text unchanged when there is only one. */
    internal fun greetingVariant(text: String, turn: Int): String {
        val variants = text.split('|').filter { it.isNotBlank() }
        return when {
            variants.isEmpty() -> text
            variants.size == 1 -> variants.single()
            else -> variants[Math.floorMod(turn, variants.size)]
        }
    }

    val EMPTY_PROMPT get() = tr(R.string.chat_empty_prompt)

    
    enum class ExampleKind { Web, Follow, GroupChat, Share, Alarm, Schedule }
    data class Example(val kind: ExampleKind, val title: String, val prompt: String)

    
    val promos get() = listOf(
        Example(ExampleKind.Web, tr(R.string.chat_example_github_star_title), tr(R.string.chat_example_github_star)),
        Example(ExampleKind.Follow, tr(R.string.chat_example_follow_title), tr(R.string.chat_example_follow)),
        Example(ExampleKind.GroupChat, tr(R.string.chat_example_group_summary_title), tr(R.string.chat_example_group_summary)),
        Example(ExampleKind.Share, tr(R.string.chat_example_share_title), tr(R.string.chat_example_share)),
    )

    
    val examples get() = listOf(
        Example(ExampleKind.Alarm, tr(R.string.chat_example_alarms_title), tr(R.string.chat_example_alarms)),
        Example(ExampleKind.Schedule, tr(R.string.chat_example_schedule_title), tr(R.string.chat_example_schedule)),
    )

    fun recommendationSeeds(): List<Pair<String, String>> = examples.map { it.title to it.prompt }

    
    fun retiredRecommendationSeeds(context: android.content.Context): List<Pair<String, String>> {
        val ids = listOf(
            R.string.chat_example_pdf_title to R.string.chat_example_pdf,
            R.string.chat_example_github_star_title to R.string.chat_example_github_star,
            R.string.chat_example_follow_title to R.string.chat_example_follow,
            R.string.chat_example_group_summary_title to R.string.chat_example_group_summary,
        )
        return com.shlok.ezer.i18n.AppLanguage.entries.mapNotNull { it.tag }.flatMap { tag ->
            val config = android.content.res.Configuration(context.resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(tag))
            val res = context.createConfigurationContext(config).resources
            ids.mapNotNull { (t, p) -> runCatching { res.getString(t) to res.getString(p) }.getOrNull() }
        }.distinct()
    }

    
    const val APP_TITLE = "Ezer"

    
    fun title(exchanges: List<Exchange>): String =
        exchanges.firstOrNull { it.goal.isNotBlank() }?.goal?.let(::plainTitle).orEmpty()

    
    fun plainTitle(text: String): String =
        ScreenCopy.plain(AttachmentMessage.plain(QuoteMessage.words(AttachedPage.words(PageValues.plain(text))))).lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    
    fun branchTitle(base: String, suffix: String, max: Int = 24): String {
        val room = (max - suffix.length).coerceAtLeast(0)
        var end = 0
        var taken = 0
        while (end < base.length && taken < room) {
            end += Character.charCount(base.codePointAt(end))
            taken++
        }
        return base.substring(0, end).trimEnd() + suffix
    }

    enum class Tone { Accent, Warn, Ok }

    
    val KEPT_PAGE: String get() = tr(R.string.kept_chat_sub)

    
    fun subtitle(ex: Exchange?, place: String?): Pair<String, Tone>? = when (ex?.status) {
        null -> null
        ExchangeStatus.Working -> (if (place.isNullOrBlank()) tr(R.string.chat_working) else tr(R.string.chat_working_on, place)) to Tone.Accent
        ExchangeStatus.WaitingUnlock -> tr(R.string.chat_wait_unlock) to Tone.Warn
        is ExchangeStatus.Queued -> tr(R.string.chat_queued) to Tone.Accent
        is ExchangeStatus.NeedsTakeover, is ExchangeStatus.NeedsInput,
        is ExchangeStatus.NeedsConfirmation, is ExchangeStatus.Paused -> tr(R.string.chat_waiting_for_you) to Tone.Warn
        else -> null
    }

    
    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = s % 3600 / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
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

    fun placeholder(mode: ComposerMode, hasHistory: Boolean): String = when (mode) {
        ComposerMode.Busy -> tr(R.string.chat_placeholder_busy)
        ComposerMode.Answer -> tr(R.string.chat_placeholder_answer)
        ComposerMode.Idle -> if (hasHistory) tr(R.string.chat_placeholder_more) else EMPTY_PROMPT
    }

    
    fun voicePlaceholder(mode: ComposerMode): String = when (mode) {
        ComposerMode.Busy -> tr(R.string.voice_placeholder_busy)
        ComposerMode.Answer -> tr(R.string.voice_placeholder_answer)
        ComposerMode.Idle -> tr(R.string.voice_placeholder_idle)
    }
}
