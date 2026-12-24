package com.shlok.ezer.channel.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.channels.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.channel.ChannelGroupPolicy
import com.shlok.ezer.ui.components.DetailNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme

/**
 * Shared 3-toggle Server & Group `@mention` section + platform setup guide for Telegram, Discord, and Slack.
 * All three toggles default to false (DMs only, owner only, chat-only for others).
 */
@Composable
internal fun ChannelGroupMentionSection(
    policy: ChannelGroupPolicy,
    onPolicyChange: (ChannelGroupPolicy) -> Unit,
    setupSteps: List<Pair<String, String>>,
    setupNote: String? = null,
    enabled: Boolean = true,
) {
    val c = EzerTheme.colors
    var confirmPhoneTasks by remember { mutableStateOf(false) }

    GroupLabel(stringResource(R.string.channel_group_section_title))
    GroupCard {
        ListRow(
            icon = EzerIcons.Chats,
            title = stringResource(R.string.channel_group_allow_title),
            first = true,
            onClick = if (enabled) ({
                val next = !policy.allowGroupMentions
                onPolicyChange(
                    if (next) policy.copy(allowGroupMentions = true)
                    else ChannelGroupPolicy(),
                )
            }) else null,
        ) {
            EzerSwitch(
                checked = policy.allowGroupMentions,
                onCheckedChange = { next ->
                    onPolicyChange(
                        if (next) policy.copy(allowGroupMentions = true)
                        else ChannelGroupPolicy(),
                    )
                },
                enabled = enabled,
            )
        }

        if (policy.allowGroupMentions) {
            ListRow(
                icon = EzerIcons.Person,
                title = stringResource(R.string.channel_group_anyone_title),
                subtitle = stringResource(R.string.channel_group_anyone_sub),
                onClick = if (enabled) ({
                    val next = !policy.allowAnyone
                    onPolicyChange(
                        policy.copy(
                            allowAnyone = next,
                            allowNonOwnerPhoneTasks = if (next) policy.allowNonOwnerPhoneTasks else false,
                        ),
                    )
                }) else null,
            ) {
                EzerSwitch(
                    checked = policy.allowAnyone,
                    onCheckedChange = { next ->
                        onPolicyChange(
                            policy.copy(
                                allowAnyone = next,
                                allowNonOwnerPhoneTasks = if (next) policy.allowNonOwnerPhoneTasks else false,
                            ),
                        )
                    },
                    enabled = enabled,
                )
            }

            if (policy.allowAnyone) {
                ListRow(
                    icon = EzerIcons.Phone,
                    title = stringResource(R.string.channel_group_phone_others_title),
                    onClick = if (enabled) ({
                        if (policy.allowNonOwnerPhoneTasks) {
                            onPolicyChange(policy.copy(allowNonOwnerPhoneTasks = false))
                        } else {
                            confirmPhoneTasks = true
                        }
                    }) else null,
                ) {
                    EzerSwitch(
                        checked = policy.allowNonOwnerPhoneTasks,
                        onCheckedChange = { next ->
                            if (!next) {
                                onPolicyChange(policy.copy(allowNonOwnerPhoneTasks = false))
                            } else {
                                confirmPhoneTasks = true
                            }
                        },
                        enabled = enabled,
                    )
                }
            }
        }
    }

    if (policy.allowGroupMentions && setupSteps.isNotEmpty()) {
        GroupLabel(stringResource(R.string.channel_group_setup_title))
        GroupCard(note = setupNote) {
            setupSteps.forEachIndexed { index, (title, subtitle) ->
                ListRow(
                    icon = EzerIcons.Info,
                    title = title,
                    subtitle = subtitle,
                    first = index == 0,
                )
            }
        }
    }

    if (confirmPhoneTasks) {
        EzerDialog(
            onDismissRequest = { confirmPhoneTasks = false },
            title = { Text(stringResource(R.string.channel_group_phone_warn_title)) },
            text = { Text(stringResource(R.string.channel_group_phone_warn_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmPhoneTasks = false
                    onPolicyChange(policy.copy(allowNonOwnerPhoneTasks = true))
                }) {
                    Text(stringResource(R.string.channel_group_phone_warn_confirm), color = c.bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPhoneTasks = false }) {
                    Text(stringResource(DesignR.string.cancel))
                }
            },
        )
    }
}

@Composable
internal fun ChannelDetails(paragraphs: List<String>, capabilitiesTitle: String, capabilities: List<Pair<String, String>>) {
    val caps = capabilitiesTitle + "\n" + capabilities.joinToString("\n") { (name, state) -> "· $name — $state" }
    DetailNote("", (paragraphs + caps).joinToString("\n\n"), Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp))
}
