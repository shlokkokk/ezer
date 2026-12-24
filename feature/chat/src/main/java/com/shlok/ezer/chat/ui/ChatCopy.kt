package com.shlok.ezer.chat.ui

import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.core.agent.AttachedPage
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.task.R as TaskR
import com.shlok.ezer.platform.R as PlatformR
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.miniapp.PageValues
import com.shlok.ezer.i18n.elapsedClock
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

    val EMPTY_PROMPT get() = tr(DesignR.string.chat_empty_prompt)

    
    enum class ExampleKind { Web, Follow, GroupChat, Share, Alarm, Schedule }
    data class Example(val kind: ExampleKind, val title: String, val prompt: String)

    
    val promos get() = listOf(
        Example(ExampleKind.Web, tr(PlatformR.string.chat_example_github_star_title), tr(PlatformR.string.chat_example_github_star)),
        Example(ExampleKind.Follow, tr(PlatformR.string.chat_example_follow_title), tr(PlatformR.string.chat_example_follow)),
        Example(ExampleKind.GroupChat, tr(PlatformR.string.chat_example_group_summary_title), tr(PlatformR.string.chat_example_group_summary)),
        Example(ExampleKind.Share, tr(R.string.chat_example_share_title), tr(R.string.chat_example_share)),
    )

    
    val examples get() = listOf(
        Example(ExampleKind.Alarm, tr(PlatformR.string.chat_example_alarms_title), tr(PlatformR.string.chat_example_alarms)),
        Example(ExampleKind.Schedule, tr(PlatformR.string.chat_example_schedule_title), tr(PlatformR.string.chat_example_schedule)),
    )

    fun recommendationSeeds(): List<Pair<String, String>> = examples.map { it.title to it.prompt }

    
    fun retiredRecommendationSeeds(context: android.content.Context): List<Pair<String, String>> =
        com.shlok.ezer.i18n.TaskUiCopy.retiredRecommendationSeeds(context)

    
    const val APP_TITLE = "Ezer"

    
    fun title(exchanges: List<Exchange>): String =
        exchanges.firstOrNull { it.goal.isNotBlank() }?.goal?.let(::plainTitle).orEmpty()

    
    fun plainTitle(text: String): String = com.shlok.ezer.chat.ChatTitleFormat.plainTitle(text)

    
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
        is ExchangeStatus.Queued -> tr(TaskR.string.chat_queued) to Tone.Accent
        is ExchangeStatus.NeedsTakeover, is ExchangeStatus.NeedsInput,
        is ExchangeStatus.NeedsConfirmation, is ExchangeStatus.Paused -> tr(TaskR.string.chat_waiting_for_you) to Tone.Warn
        else -> null
    }

    
    fun clock(ms: Long): String = elapsedClock(ms)

    
    fun effectLabel(effect: String?): String = com.shlok.ezer.i18n.TaskUiCopy.effectLabel(effect)

    
    fun declinedLabel(code: String?): String? = com.shlok.ezer.i18n.TaskUiCopy.declinedLabel(code)

    fun placeholder(mode: ComposerMode, hasHistory: Boolean): String = when (mode) {
        ComposerMode.Busy -> tr(DesignR.string.chat_placeholder_busy)
        ComposerMode.Answer -> tr(R.string.chat_placeholder_answer)
        ComposerMode.Idle -> if (hasHistory) tr(R.string.chat_placeholder_more) else EMPTY_PROMPT
    }

    
    fun voicePlaceholder(mode: ComposerMode): String = when (mode) {
        ComposerMode.Busy -> tr(R.string.voice_placeholder_busy)
        ComposerMode.Answer -> tr(R.string.voice_placeholder_answer)
        ComposerMode.Idle -> tr(R.string.voice_placeholder_idle)
    }
}
