package com.shlok.ezer

import android.content.Context
import android.text.format.DateFormat
import com.shlok.ezer.calls.CallRuntime
import com.shlok.ezer.calls.lastCallAt
import com.shlok.ezer.chat.ui.BoardFacts
import com.shlok.ezer.chat.ui.BoardNow
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.engine.trigger.upcoming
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

private const val SOON_MS = 24 * 60 * 60_000L

/** What the tiles of the menu say about now, and the one line above the chats. Starts nothing. */
internal fun boardFactsOf(context: Context, callsOrNull: CallRuntime?): BoardFacts {
    /** One part that cannot be read must not hide the others. */
    fun <T> part(name: String, read: () -> T?): T? = runCatching(read)
        .onFailure { EzerLog.w("Board", "$name cannot be read: ${it.javaClass.simpleName}") }.getOrNull()

    fun time(ms: Long) = formatPlanTime(ms, DateFormat.is24HourFormat(context))
    val now = System.currentTimeMillis()
    val plan = part("plans") {
        TriggerRuntime.snapshot(context).triggers.filter { it.enabled }
            .mapNotNull { plan -> upcoming(plan, now, 1).firstOrNull()?.takeIf { it >= now }?.let { plan to it } }.minByOrNull { it.second }
    }
    val answering = part("calls") { callsOrNull?.state?.value?.backgroundStandbyRunning } == true
    val lines = mapOf(
        "plans" to plan?.let { S.chat.tilePlansNext(time = time(it.second)) },
        "calls" to if (answering) S.chat.tileCallsOn else part("calls") { lastCallAt(context)?.let { S.chat.tileCallsLast(time = time(it)) } },
        "channels" to part("channels") {
            listOfNotNull(
                S.design.telegramTitle.takeIf { TelegramRuntime.of(context).store.account() != null },
                S.design.discordTitle.takeIf { DiscordRuntime.of(context).account.value != null },
                S.design.slackTitle.takeIf { SlackRuntime.of(context).account.value != null },
            ).joinToString(S.data.listSep).ifEmpty { null }
        },
    )
    return BoardFacts(
        lines.mapNotNull { (key, line) -> line?.let { key to it } }.toMap(),
        when {
            plan != null && plan.second - now < SOON_MS ->
                BoardNow("plans", soonLine(time(plan.second), plan.first))
            answering -> BoardNow("calls", S.chat.nowCalls)
            else -> null
        },
    )
}

/** The feed of a mini app has no words of its own, so only its time is told. */
private fun soonLine(time: String, plan: TriggerDefinition): String {
    val name = (plan.reminderText ?: plan.goal).trim().lineSequence().first()
    return if (plan.miniappFeed != null || name.isEmpty()) S.chat.tilePlansNext(time = time) else S.chat.nowPlan(time = time, name = name)
}
