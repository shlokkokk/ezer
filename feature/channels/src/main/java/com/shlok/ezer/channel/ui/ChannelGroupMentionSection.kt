package com.shlok.ezer.channel.ui

import com.shlok.ezer.ui.components.pageStart
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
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
import androidx.compose.ui.unit.dp
import com.shlok.ezer.channel.ChannelGroupPolicy
import com.shlok.ezer.ui.components.DetailNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.channels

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
    val ask = rememberAsk()

    GroupLabel(S.channels.channelGroupSectionTitle)
    GroupCard {
        ListRow(
            icon = EzerIcons.Chats,
            title = S.channels.channelGroupAllowTitle,
            first = true,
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
                title = S.channels.channelGroupAnyoneTitle,
                subtitle = S.channels.channelGroupAnyoneSub,
            ) {
                EzerSwitch(
                    checked = policy.allowAnyone,
                    onCheckedChange = { next ->
                        if (next) ask(Question(S.channels.channelGroupAnyoneAsk, S.channels.channelGroupAnyoneAskBody, S.channels.channelGroupAnyoneAskYes)) {
                            onPolicyChange(policy.copy(allowAnyone = true))
                        } else onPolicyChange(policy.copy(allowAnyone = false, allowNonOwnerPhoneTasks = false))
                    },
                    enabled = enabled,
                )
            }

            if (policy.allowAnyone) {
                ListRow(
                    icon = EzerIcons.Phone,
                    title = S.channels.channelGroupPhoneOthersTitle,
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
        GroupLabel(S.channels.channelGroupSetupTitle)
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
            title = { Text(S.channels.channelGroupPhoneWarnTitle) },
            text = { Text(S.channels.channelGroupPhoneWarnBody) },
            confirmButton = {
                TextButton(onClick = {
                    confirmPhoneTasks = false
                    onPolicyChange(policy.copy(allowNonOwnerPhoneTasks = true))
                }) {
                    Text(S.channels.channelGroupPhoneWarnConfirm, color = c.bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPhoneTasks = false }) {
                    Text(S.design.cancel)
                }
            },
        )
    }
}

@Composable
internal fun ChannelDetails(paragraphs: List<String>, capabilitiesTitle: String, capabilities: List<Pair<String, String>>) {
    val caps = capabilitiesTitle + "\n" + capabilities.joinToString("\n") { (name, state) -> "· $name — $state" }
    DetailNote("", (paragraphs + caps).joinToString("\n\n"), Modifier.padding(start = pageStart(), end = pageStart(), top = 4.dp, bottom = 12.dp))
}
