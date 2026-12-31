package com.shlok.ezer.settings.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.strings.platform
import com.shlok.ezer.ui.components.ApprovalRows
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.ui.components.GroupLabel
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.settings.PersonaStore
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme

/** Who Ezer is and what it knows: persona, memory, skills, saved tasks and notifications. */
@Composable
internal fun AssistantSettings(
    summaries: SettingsRowSummaries,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    onOpenPersonas: (() -> Unit)? = null,
    onOpenMemory: (() -> Unit)? = null,
    onOpenSkills: (() -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) = PageScaffold(S.settings.sectionAssistant, onBack, scrollState = scrollState) {
    if (onOpenPersonas != null || onOpenMemory != null || onOpenSkills != null) {
        GroupCard {
            onOpenPersonas?.let { open ->
                val personas = (LocalContext.current.applicationContext as? PersonaStore.Owner)?.personas
                ListRow(EzerIcons.Person, S.design.personaTitle, first = true, onClick = open) {
                    if (personas != null) RowValue(personaSummaryValue(personas))
                    RowChevron()
                }
            }
            onOpenMemory?.let { open ->
                ListRow(EzerIcons.Book, S.design.memoryMemory, first = onOpenPersonas == null, onClick = open, modifier = Modifier.testTag("settings-memory")) {
                    summaries.memoryCount?.let { count -> RowValue(S.settings.memoryCount(count = count)) }
                    RowChevron()
                }
            }
            onOpenSkills?.let { open ->
                ListRow(
                    EzerIcons.Wrench, S.design.memorySkills, first = onOpenPersonas == null && onOpenMemory == null,
                    onClick = open, modifier = Modifier.testTag("settings-skills"),
                ) {
                    summaries.skillsCount?.let { count -> RowValue(S.settings.skillsCount(count = count)) }
                    RowChevron()
                }
            }
        }
    }
    GroupCard {
        ListRow(EzerIcons.Bookmark, S.design.recommendationsTitle, first = true, onClick = { onOpenPage(SettingsPage.Recommendations) }) { RowChevron() }
        ListRow(EzerIcons.Ripple, S.design.proactiveTitle, S.settings.proactiveRowSub, onClick = { onOpenPage(SettingsPage.Proactive) }) {
            if (summaries.noticesBlocked) RowValue(S.settings.noticesNeedAccessShort, ValueTone.Warn)
            else RowValue(if (summaries.readNotices) S.design.stateOn else S.design.stateOff)
            RowChevron()
        }
    }
}

/** Speech in and out, voice calls in the app and phone calls. The pages belong to other features. */
@Composable
internal fun VoiceCallsSettings(
    onBack: () -> Unit,
    onOpen: (SettingsRoute) -> Unit,
    values: VoiceChoices = rememberVoiceChoices(),
    scrollState: ScrollState = rememberScrollState(),
    handsFree: (@Composable () -> Unit)? = null,
    callsOn: Boolean? = null,
    callStepsLeft: Int = 0,
) = PageScaffold(S.settings.sectionVoice, onBack, scrollState = scrollState) {
    fun model(route: SettingsModelRoute): () -> Unit = { onOpen(SettingsRoute.ModelRoute(route)) }
    if (handsFree != null) {
        GroupLabel(S.settings.handsFree)
        handsFree()
        GroupLabel(S.settings.voiceTalking)
    }
    GroupCard {
        ListRow(EzerIcons.Mic, S.voiceEngine.hubStt, first = true, onClick = model(SettingsModelRoute.Speech)) { ChosenValue(values.input); RowChevron() }
        ListRow(EzerIcons.Sound, S.voiceEngine.hubTts, onClick = model(SettingsModelRoute.Voice)) { ChosenValue(values.aloud); RowChevron() }
    }
    GroupCard {
        ListRow(EzerIcons.Wave, S.voiceEngine.hubCallMode, first = true, onClick = model(SettingsModelRoute.CallMode)) { ChosenValue(values.calls); RowChevron() }
        ListRow(EzerIcons.Handset, S.settings.phoneCalls, onClick = { onOpen(if (callStepsLeft > 0) SettingsRoute.CallsAt("Checklist") else SettingsRoute.Calls) }, modifier = Modifier.testTag("phone-calls-row")) {
            when {
                callStepsLeft > 0 -> RowValue(S.settings.callsStepsLeft(count = callStepsLeft), ValueTone.Warn)
                callsOn != null -> RowValue(if (callsOn) S.design.stateOn else S.design.stateOff)
            }
            RowChevron()
        }
    }
    GroupCard {
        ListRow(EzerIcons.Cloud, S.voiceEngine.hubServices, first = true, onClick = model(SettingsModelRoute.VoiceServices)) { RowChevron() }
        ListRow(EzerIcons.Download, S.voiceEngine.packsTitle, onClick = model(SettingsModelRoute.VoicePacks)) { RowChevron() }
    }
}

/** Orange when it is on but nothing is chosen for it, so it cannot work. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.ChosenValue(value: String) = RowValue(value, if (value == S.voiceEngine.hubNone) ValueTone.Warn else ValueTone.Plain)

/** Everything that talks to Ezer from outside, or that Ezer talks to. */
@Composable
internal fun ConnectionsSettings(
    summaries: SettingsRowSummaries,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) = PageScaffold(S.settings.sectionConnections, onBack, scrollState = scrollState) {
    GroupCard {
        val channels = summaries.channelsAsking.takeIf { it.isNotEmpty() }?.let(::channelsNeedYou)
        ListRow(EzerIcons.Chats, S.design.messagingChannelsTitle, S.settings.messagingChannelsRowSub.takeIf { channels == null }, detail = channels, detailColor = EzerTheme.colors.warn, first = true, onClick = { onOpenPage(SettingsPage.MessagingChannels) }) {
            if (channels == null) MessagingChannelsSummary(summaries.connectedChannels)
            RowChevron()
        }
        summaries.computerAccess?.let { on ->
            ListRow(EzerIcons.Desktop, S.design.mcpTitle, S.settings.computerAccessRowSub, onClick = { onOpenPage(SettingsPage.ComputerAccess) }) {
                RowValue(
                    when {
                        on && summaries.connectedAis > 0 -> S.settings.connectAisInUse(count = summaries.connectedAis)
                        on -> S.design.stateOn
                        else -> S.design.stateOff
                    },
                )
                RowChevron()
            }
        }
        summaries.mcpServersCount?.let { count ->
            ListRow(EzerIcons.Link, S.design.mcpServersTitle, S.settings.mcpServersRowSub, onClick = { onOpenPage(SettingsPage.McpServers) }) {
                RowValue(S.settings.mcpServersCount(count = count))
                RowChevron()
            }
        }
    }
}

/** What Ezer may touch: this is the only home of permissions and app access. */
@Composable
internal fun SafetySettings(
    permissions: Pair<String, ValueTone>?,
    blockedApps: Int,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    scrollState: ScrollState = rememberScrollState(),
    approval: ApprovalMode? = null,
    onApproval: (ApprovalMode) -> Unit = {},
) = PageScaffold(S.settings.sectionSafety, onBack, scrollState = scrollState) {
    approval?.let {
        GroupLabel(S.platform.approvalTitle, Modifier.focusHighlightTarget(SettingsFocusKey.APPROVAL))
        GroupCard { ApprovalRows(it, onApproval) }
        Text(S.settings.approvalNote, Modifier.padding(vertical = 8.dp), style = EzerType.Caption, color = EzerTheme.colors.ink3)
    }
    GroupCard {
        ListRow(EzerIcons.Shield, S.settings.permissions, S.settings.permissionsRowSub, first = true, onClick = { onOpenPage(SettingsPage.Permissions) }) {
            permissions?.let { (value, tone) -> RowValue(value, tone) }
            RowChevron()
        }
        ListRow(EzerIcons.Apps, S.settings.appaccessTitle, S.settings.appaccessRowSub, onClick = { onOpenPage(SettingsPage.AppAccess) }) {
            if (blockedApps > 0) RowValue(S.settings.appaccessBlockedCount(count = blockedApps))
            RowChevron()
        }
        ListRow(EzerIcons.Person, S.settings.peopleTitle, S.settings.peopleRowSub, onClick = { onOpenPage(SettingsPage.People) }) { RowChevron() }
        ListRow(EzerIcons.Check, S.settings.trustedTitle, S.settings.trustedRowSub, onClick = { onOpenPage(SettingsPage.Trusted) }) { RowChevron() }
    }
}

/** What the last page of the settings shows about the parts that are not on every phone. */
internal data class AppToolRows(
    /** Null while it is still being read. */
    val proxy: String? = null,
    val proxyNote: String? = null,
    val sandbox: SandboxStatus? = null,
    val pluginsCount: Int? = null,
    val root: Boolean = false,
    val rootCommands: Boolean = false,
    val developer: Boolean = false,
)

/** The app itself: look, language, data, the tools it works with, and its version. */
@Composable
internal fun AppSettings(
    summaries: SettingsRowSummaries,
    language: String?,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    onOpenAbout: () -> Unit,
    tools: AppToolRows = AppToolRows(),
    onOpenProxy: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) = PageScaffold(S.settings.sectionApp, onBack, scrollState = scrollState) {
    GroupCard {
        LanguageAppearanceRow(language, first = true) { onOpenPage(SettingsPage.Language) }
        ListRow(EzerIcons.Data, S.design.backupTitle, onClick = { onOpenPage(SettingsPage.Backup) }) { RowChevron() }
    }
    val sandbox = tools.sandbox?.takeIf { it !is SandboxStatus.Unsupported }
    if (tools.pluginsCount != null || sandbox != null || tools.root || tools.proxy != null) {
        GroupLabel(S.settings.extensions)
        GroupCard {
            var first = true
            fun take(): Boolean = first.also { first = false }
            tools.pluginsCount?.let {
                ListRow(EzerIcons.Cube, S.design.pluginsTitle, first = take(), onClick = { onOpenPage(SettingsPage.Plugins) }) {
                    RowValue(S.settings.pluginsCount(count = it)); RowChevron()
                }
            }
            sandbox?.let {
                ListRow(EzerIcons.Terminal, S.settings.sandbox, S.settings.sandboxSub, first = take(), onClick = { onOpenPage(SettingsPage.Sandbox) }) {
                    RowValue(sandboxValue(it)); RowChevron()
                }
            }
            tools.proxy?.let {
                ListRow(EzerIcons.Cloud, NetProxyCopy.TITLE, tools.proxyNote, first = take(), onClick = onOpenProxy) {
                    RowValue(NetProxyCopy.value(it)); RowChevron()
                }
            }
            if (tools.root) {
                ListRow(EzerIcons.Key, PhoneSetupCopy.ROOT_GROUP, PhoneSetupCopy.rootEntryLine(tools.rootCommands), first = take(), onClick = { onOpenPage(SettingsPage.Root) }) {
                    RowChevron()
                }
            }
        }
    }
    GroupCard {
        if (tools.developer) {
            ListRow(EzerIcons.Code, S.settings.developer, first = true, onClick = { onOpenPage(SettingsPage.Developer) }) { RowChevron() }
        }
        ListRow(EzerIcons.Info, S.design.settingsAbout, first = !tools.developer, onClick = onOpenAbout) {
            summaries.aboutTrailing?.let { it() }
            RowChevron()
        }
    }
}

private fun sandboxValue(s: SandboxStatus): String = when (s) {
    is SandboxStatus.Ready -> S.settings.sandboxReady
    is SandboxStatus.Installing -> S.settings.sandboxPreparing
    is SandboxStatus.Broken -> S.settings.pillNeedsAttention
    else -> S.settings.sandboxNotPrepared
}
