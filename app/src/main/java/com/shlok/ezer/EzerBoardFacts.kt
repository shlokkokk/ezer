package com.shlok.ezer

import android.content.Context
import android.text.format.DateFormat
import com.shlok.ezer.calls.CallRuntime
import com.shlok.ezer.calls.lastCallAt
import com.shlok.ezer.core.trigger.upcoming
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.discord.DiscordRuntime
import com.shlok.ezer.slack.SlackRuntime
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.task.ui.formatPlanTime
import com.shlok.ezer.telegram.TelegramRuntime

/** What the wide tiles of the menu say about now, by the key of the tile. A tile without anything new is left out. Starts nothing. */
internal fun boardFactsOf(context: Context, callsOrNull: CallRuntime?): Map<String, String> {
    /** One part that cannot be read must not hide the others. */
    fun part(name: String, read: () -> String?): Pair<String, String>? = runCatching(read)
        .onFailure { EzerLog.w("Board", "$name cannot be read: ${it.javaClass.simpleName}") }.getOrNull()?.let { name to it }

    fun time(ms: Long) = formatPlanTime(ms, DateFormat.is24HourFormat(context))
    return listOfNotNull(
        part("plans") {
            val now = System.currentTimeMillis()
            TriggerRuntime.snapshot(context).triggers.filter { it.enabled }.mapNotNull { upcoming(it, now, 1).firstOrNull() }.filter { it >= now }.minOrNull()
                ?.let { S.chat.tilePlansNext(time = time(it)) }
        },
        part("calls") {
            if (callsOrNull?.state?.value?.backgroundStandbyRunning == true) S.chat.tileCallsOn
            else lastCallAt(context)?.let { S.chat.tileCallsLast(time = time(it)) }
        },
        part("channels") {
            listOfNotNull(
                S.design.telegramTitle.takeIf { TelegramRuntime.of(context).store.account() != null },
                S.design.discordTitle.takeIf { DiscordRuntime.of(context).account.value != null },
                S.design.slackTitle.takeIf { SlackRuntime.of(context).account.value != null },
            ).joinToString(S.data.listSep).ifEmpty { null }
        },
    ).toMap()
}
