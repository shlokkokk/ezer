package com.shlok.ezer.settings.ui

import com.shlok.ezer.design.R as DesignR
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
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
        stringResource(DesignR.string.messaging_channels_title),
        onBack = onBack,
        scrollState = scrollState,
    ) {
        PageIntro(stringResource(R.string.messaging_channels_intro))

        GroupLabel(stringResource(R.string.messaging_channels_section))
        GroupCard {
            ListRow(
                EzerIcons.Message,
                stringResource(DesignR.string.telegram_title),
                subtitle = stringResource(R.string.messaging_telegram_subtitle),
                first = true,
                onClick = onOpenTelegram,
            ) {
                telegramBadge?.invoke()
                RowChevron()
            }
            if (hasDiscord) {
                ListRow(
                    EzerIcons.Message,
                    stringResource(DesignR.string.discord_title),
                    subtitle = stringResource(R.string.discord_entry_subtitle),
                    onClick = onOpenDiscord,
                ) {
                    discordBadge?.invoke()
                    RowChevron()
                }
            }
            if (hasSlack) {
                ListRow(
                    EzerIcons.Message,
                    stringResource(DesignR.string.slack_title),
                    subtitle = stringResource(R.string.slack_entry_subtitle),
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
        if (connectedCount > 0) stringResource(R.string.messaging_channels_connected_count, connectedCount)
        else stringResource(R.string.messaging_channels_none_connected),
    )
}

internal fun countConnectedChannels(
    telegramConnected: Boolean,
    discordConnected: Boolean,
    slackConnected: Boolean,
): Int = listOf(telegramConnected, discordConnected, slackConnected).count { it }
