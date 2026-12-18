package com.shlok.ezer.settings.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.R
import com.shlok.ezer.channel.ChannelConnectionState
import com.shlok.ezer.discord.DiscordRuntime
import com.shlok.ezer.discord.ui.DiscordEntryStatus
import com.shlok.ezer.slack.SlackRuntime
import com.shlok.ezer.slack.ui.SlackEntryStatus
import com.shlok.ezer.telegram.ui.TelegramEntryStatus
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.theme.EzerIcons

/**
 * Hub screen grouping all remote messaging channels (Telegram, Discord, Slack)
 * with live connection badges and one-tap navigation into each platform's settings.
 */
@Composable
internal fun MessagingChannelsScreen(
    telegramState: ChannelConnectionState,
    telegramBound: Boolean,
    onOpenTelegram: () -> Unit,
    discord: DiscordRuntime?,
    onOpenDiscord: () -> Unit,
    slack: SlackRuntime?,
    onOpenSlack: () -> Unit,
    onBack: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) {
    PageScaffold(
        stringResource(R.string.messaging_channels_title),
        onBack = onBack,
        scrollState = scrollState,
    ) {
        PageIntro(stringResource(R.string.messaging_channels_intro))

        GroupLabel(stringResource(R.string.messaging_channels_section))
        GroupCard {
            ListRow(
                EzerIcons.Message,
                stringResource(R.string.telegram_title),
                subtitle = stringResource(R.string.messaging_telegram_subtitle),
                first = true,
                onClick = onOpenTelegram,
            ) {
                TelegramEntryStatus(telegramState, telegramBound)
                RowChevron()
            }
            if (discord != null) {
                ListRow(
                    EzerIcons.Message,
                    stringResource(R.string.discord_title),
                    subtitle = stringResource(R.string.discord_entry_subtitle),
                    onClick = onOpenDiscord,
                ) {
                    StatusPill(DiscordEntryStatus(discord))
                    RowChevron()
                }
            }
            if (slack != null) {
                ListRow(
                    EzerIcons.Message,
                    stringResource(R.string.slack_title),
                    subtitle = stringResource(R.string.slack_entry_subtitle),
                    onClick = onOpenSlack,
                ) {
                    StatusPill(SlackEntryStatus(slack))
                    RowChevron()
                }
            }
        }
    }
}

/** Concise live status summary shown on the Settings Home "Messaging channels" row. */
@Composable
internal fun RowScope.MessagingChannelsSummary(
    telegramState: ChannelConnectionState,
    discord: DiscordRuntime?,
    slack: SlackRuntime?,
) {
    val discordState = discord?.state?.collectAsState()?.value
    val slackState = slack?.state?.collectAsState()?.value
    val connectedCount = countConnectedChannels(
        telegramConnected = telegramState is ChannelConnectionState.Connected,
        discordConnected = discordState is ChannelConnectionState.Connected,
        slackConnected = slackState is ChannelConnectionState.Connected,
    )
    RowValue(
        if (connectedCount > 0) stringResource(R.string.messaging_channels_connected_count, connectedCount)
        else stringResource(R.string.messaging_channels_none_connected),
    )
}

internal fun countConnectedChannels(
    telegramConnected: Boolean,
    discordConnected: Boolean,
    slackConnected: Boolean,
): Int = listOf(telegramConnected, discordConnected, slackConnected).count { it }
