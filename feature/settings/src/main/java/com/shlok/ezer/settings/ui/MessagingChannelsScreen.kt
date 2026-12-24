package com.shlok.ezer.settings.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

/**
 * Hub screen grouping all remote messaging channels (Telegram, Discord, Slack)
 * with live connection badges and one-tap navigation into each platform's settings.
 */
@Composable
internal fun MessagingChannelsScreen(
    telegramBadge: (@Composable () -> Unit)?,
    onOpenTelegram: () -> Unit,
    hasDiscord: Boolean,
    discordBadge: (@Composable () -> Unit)?,
    onOpenDiscord: () -> Unit,
    hasSlack: Boolean,
    slackBadge: (@Composable () -> Unit)?,
    onOpenSlack: () -> Unit,
    onBack: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) {
    PageScaffold(
        S.design.messagingChannelsTitle,
        onBack = onBack,
        scrollState = scrollState,
    ) {
        PageIntro(S.settings.messagingChannelsIntro)

        GroupLabel(S.settings.messagingChannelsSection)
        GroupCard {
            ListRow(
                EzerIcons.Message,
                S.design.telegramTitle,
                subtitle = S.settings.messagingTelegramSubtitle,
                first = true,
                onClick = onOpenTelegram,
            ) {
                telegramBadge?.invoke()
                RowChevron()
            }
            if (hasDiscord) {
                ListRow(
                    EzerIcons.Message,
                    S.design.discordTitle,
                    subtitle = S.settings.discordEntrySubtitle,
                    onClick = onOpenDiscord,
                ) {
                    discordBadge?.invoke()
                    RowChevron()
                }
            }
            if (hasSlack) {
                ListRow(
                    EzerIcons.Message,
                    S.design.slackTitle,
                    subtitle = S.settings.slackEntrySubtitle,
                    onClick = onOpenSlack,
                ) {
                    slackBadge?.invoke()
                    RowChevron()
                }
            }
        }
    }
}

/** Concise live status summary shown on the Settings Home "Messaging channels" row. */
@Composable
internal fun RowScope.MessagingChannelsSummary(connectedCount: Int) {
    RowValue(
        if (connectedCount > 0) S.settings.messagingChannelsConnectedCount(count = connectedCount)
        else S.settings.messagingChannelsNoneConnected,
    )
}

/** Names the one that needs something, or says how many do. */
internal fun channelsNeedYou(asking: List<String>): String =
    asking.singleOrNull()?.let { S.settings.channelNeedsYou(channel = it) } ?: S.settings.channelsNeedYou(count = asking.size)

fun countConnectedChannels(
    telegramConnected: Boolean,
    discordConnected: Boolean,
    slackConnected: Boolean,
): Int = listOf(telegramConnected, discordConnected, slackConnected).count { it }
