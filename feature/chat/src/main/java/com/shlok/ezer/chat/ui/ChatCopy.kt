package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.i18n.elapsedClock
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.taskEngine

object ChatCopy {
    /** Which wording of a greeting this app launch shows, when a language gives several. */
    private val turn = (System.currentTimeMillis() % 9973).toInt()

    
    fun greeting(hour: Int, turn: Int = this.turn): String = greetingVariant(
        when (hour) {
            in 5..10 -> S.chat.greetingMorning
            in 11..12 -> S.chat.greetingNoon
            in 13..17 -> S.chat.greetingAfternoon
            in 18..22 -> S.chat.greetingEvening
            else -> S.chat.greetingNight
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

    val EMPTY_PROMPT get() = S.design.chatEmptyPrompt

    
    enum class ExampleKind { Web, Follow, GroupChat, Share, Alarm, Schedule }
    data class Example(val kind: ExampleKind, val title: String, val prompt: String)

    
    val promos get() = listOf(
        Example(ExampleKind.Web, S.platform.chatExampleGithubStarTitle, S.platform.chatExampleGithubStar),
        Example(ExampleKind.Follow, S.platform.chatExampleFollowTitle, S.platform.chatExampleFollow),
        Example(ExampleKind.GroupChat, S.platform.chatExampleGroupSummaryTitle, S.platform.chatExampleGroupSummary),
        Example(ExampleKind.Share, S.chat.exampleShareTitle, S.chat.exampleShare),
    )

    
    val examples get() = listOf(
        Example(ExampleKind.Alarm, S.platform.chatExampleAlarmsTitle, S.platform.chatExampleAlarms),
        Example(ExampleKind.Schedule, S.platform.chatExampleScheduleTitle, S.platform.chatExampleSchedule),
    )

    fun recommendationSeeds(): List<Pair<String, String>> = examples.map { it.title to it.prompt }


    
    val APP_TITLE: String get() = Strings.assistant

    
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

    
    val KEPT_PAGE: String get() = S.chat.keptChatSub

    
    fun subtitle(ex: Exchange?, place: String?): Pair<String, Tone>? = when (ex?.status) {
        null -> null
        ExchangeStatus.Working -> (if (place.isNullOrBlank()) S.chat.working else S.chat.workingOn(place = place)) to Tone.Accent
        ExchangeStatus.WaitingUnlock -> S.chat.waitUnlock to Tone.Warn
        is ExchangeStatus.Queued -> S.taskEngine.chatQueued to Tone.Accent
        is ExchangeStatus.NeedsTakeover, is ExchangeStatus.NeedsInput,
        is ExchangeStatus.NeedsConfirmation, is ExchangeStatus.Paused -> S.taskEngine.chatWaitingForYou to Tone.Warn
        else -> null
    }

    
    fun clock(ms: Long): String = elapsedClock(ms)

    
    fun effectLabel(effect: String?): String = com.shlok.ezer.i18n.TaskUiCopy.effectLabel(effect)

    
    fun declinedLabel(code: String?): String? = com.shlok.ezer.i18n.TaskUiCopy.declinedLabel(code)

    fun placeholder(mode: ComposerMode, hasHistory: Boolean): String = when (mode) {
        ComposerMode.Busy -> S.design.chatPlaceholderBusy
        ComposerMode.Answer -> S.chat.placeholderAnswer
        ComposerMode.Idle -> if (hasHistory) S.chat.placeholderMore else S.chat.placeholderFirst
    }

    
    fun voicePlaceholder(mode: ComposerMode): String = when (mode) {
        ComposerMode.Busy -> S.chat.voicePlaceholderBusy
        ComposerMode.Answer -> S.chat.voicePlaceholderAnswer
        ComposerMode.Idle -> S.chat.voicePlaceholderIdle
    }
}
