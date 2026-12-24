package com.shlok.ezer.settings.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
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

/** Who Ezer is and what it knows: persona, memory, skills, saved tasks and notifications. */
@Composable
internal fun AssistantSettings(
    summaries: SettingsRowSummaries,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    onOpenPersonas: (() -> Unit)? = null,
    onOpenMemory: (() -> Unit)? = null,
    onOpenSkills: (() -> Unit)? = null,
    showDeveloper: Boolean = false,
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
        ListRow(EzerIcons.Ripple, S.design.proactiveTitle, onClick = { onOpenPage(SettingsPage.Proactive) }) {
            RowValue(if (summaries.readNotices) S.design.stateOn else S.design.stateOff)
            RowChevron()
        }
        if (showDeveloper) {
            ListRow(EzerIcons.Bug, S.design.proactiveDiagTitle, onClick = { onOpenPage(SettingsPage.ProactiveDiag) }) { RowChevron() }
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
) = PageScaffold(S.settings.sectionVoice, onBack, scrollState = scrollState) {
    fun model(route: SettingsModelRoute): () -> Unit = { onOpen(SettingsRoute.ModelRoute(route)) }
    GroupCard {
        ListRow(EzerIcons.Mic, S.voiceEngine.hubStt, first = true, onClick = model(SettingsModelRoute.Speech)) { RowValue(values.input); RowChevron() }
        ListRow(EzerIcons.Sound, S.voiceEngine.hubTts, onClick = model(SettingsModelRoute.Voice)) { RowValue(values.aloud); RowChevron() }
    }
    GroupCard {
        ListRow(EzerIcons.Handset, S.voiceEngine.hubCallMode, first = true, onClick = model(SettingsModelRoute.CallMode)) { RowValue(values.calls); RowChevron() }
        ListRow(EzerIcons.Phone, S.settings.phoneCalls, onClick = { onOpen(SettingsRoute.Calls) }) { RowChevron() }
    }
    GroupCard {
        ListRow(EzerIcons.Cloud, S.voiceEngine.hubServices, first = true, onClick = model(SettingsModelRoute.VoiceServices)) { RowChevron() }
        ListRow(EzerIcons.Download, S.voiceEngine.packsTitle, onClick = model(SettingsModelRoute.VoicePacks)) { RowChevron() }
    }
}

/** Everything that talks to Ezer from outside, or that Ezer talks to. */
@Composable
internal fun ConnectionsSettings(
    summaries: SettingsRowSummaries,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) = PageScaffold(S.settings.sectionConnections, onBack, scrollState = scrollState) {
    GroupCard {
        ListRow(EzerIcons.Chats, S.design.messagingChannelsTitle, first = true, onClick = { onOpenPage(SettingsPage.MessagingChannels) }) {
            MessagingChannelsSummary(summaries.connectedChannels)
            RowChevron()
        }
        summaries.computerAccess?.let { on ->
            ListRow(EzerIcons.Desktop, S.design.mcpTitle, onClick = { onOpenPage(SettingsPage.ComputerAccess) }) {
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
            ListRow(EzerIcons.Link, S.design.mcpServersTitle, onClick = { onOpenPage(SettingsPage.McpServers) }) {
                RowValue(S.settings.mcpServersCount(count = count))
                RowChevron()
            }
        }
    }
}

/** What Ezer may touch. Permissions and app access live under phone control and are only linked from here. */
@Composable
internal fun SafetySettings(
    permissions: Pair<String, ValueTone>?,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) = PageScaffold(S.settings.sectionSafety, onBack, scrollState = scrollState) {
    GroupCard {
        ListRow(EzerIcons.Shield, S.settings.permissions, first = true, onClick = { onOpenPage(SettingsPage.Permissions) }) {
            permissions?.let { (value, tone) -> RowValue(value, tone) }
            RowChevron()
        }
        ListRow(EzerIcons.Apps, S.settings.appaccessTitle, onClick = { onOpenPage(SettingsPage.AppAccess) }) { RowChevron() }
        ListRow(EzerIcons.Key, S.design.envVarsTitle, onClick = { onOpenPage(SettingsPage.EnvVars) }) { RowChevron() }
    }
}

/** The app itself: look, language, data, version and the technical pages. */
@Composable
internal fun AppSettings(
    summaries: SettingsRowSummaries,
    language: String?,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    onOpenAbout: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) = PageScaffold(S.settings.sectionApp, onBack, scrollState = scrollState) {
    GroupCard {
        LanguageAppearanceRow(language, first = true) { onOpenPage(SettingsPage.Language) }
        ListRow(EzerIcons.Data, S.design.backupTitle, onClick = { onOpenPage(SettingsPage.Backup) }) { RowChevron() }
        ListRow(EzerIcons.Sliders, S.settings.advanced, onClick = { onOpenPage(SettingsPage.Advanced) }) { RowChevron() }
    }
    GroupCard {
        ListRow(EzerIcons.Info, S.design.settingsAbout, first = true, onClick = onOpenAbout) {
            summaries.aboutTrailing?.let { it() }
            RowChevron()
        }
    }
}
