package com.shlok.ezer.settings.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme

/** The settings home page: search, one status card when something is wrong, and the eight sections. */
@Composable
internal fun SettingsContent(
    status: SystemStatus,
    androidRelease: String,
    /** Name of the main model, null when none is set. */
    mainModel: String?,
    onBack: () -> Unit,
    onProblem: (Problem) -> Unit,
    onOpenModels: () -> Unit,
    onOpenSection: (SettingsPage) -> Unit = {},
    /** Text and tone of the missing system permissions. */
    permissions: Pair<String, ValueTone>? = null,
    summaries: SettingsRowSummaries = SettingsRowSummaries(),
    updateVersion: String? = null,
    searchQuery: String = "",
    onSearchQuery: (String) -> Unit = {},
    searchAvailable: Set<SettingsRequirement> = emptySet(),
    searchExtras: List<SettingsSearchExtra> = emptyList(),
    /** Ids of what was opened from the search before, the newest first. */
    searchRecent: List<String> = emptyList(),
    onOpenSearchResult: (SettingsSearchEntry) -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    val check = Prerequisites.check(status, hasMainModel = mainModel != null)
    if (searchQuery.isNotEmpty()) BackHandler { onSearchQuery("") }
    PageScaffold(S.design.settingsTitle, onBack, scrollState = scrollState, viewportModifier = Modifier.imePadding()) {
        var searching by remember { mutableStateOf(false) }
        val entries = remember(searchAvailable, searchExtras) { SettingsSearchIndex.available(searchAvailable, searchExtras) }
        SettingsSearchBar(searchQuery, onSearchQuery, onFocus = { searching = it })
        Spacer(Modifier.height(12.dp))
        if (searchQuery.isNotBlank()) {
            SettingsSearchResults(searchQuery, entries, searchRecent, onOpenSearchResult)
            return@PageScaffold
        }
        if (searching) SettingsSearchAgain(searchRecent, entries, onOpenSearchResult)

        StatusSummary(check, onProblem)

        fun tag(page: SettingsPage) = Modifier.testTag("settings-section-${page.name}")
        GroupCard {
            val notices = S.settings.noticesNeedAccess.takeIf { summaries.noticesBlocked }
            ListRow(EzerIcons.Person, S.settings.sectionAssistant, S.settings.sectionAssistantSub.takeIf { notices == null }, detail = notices, detailColor = EzerTheme.colors.warn, first = true, onClick = { onOpenSection(SettingsPage.Assistant) }, modifier = tag(SettingsPage.Assistant)) {
                RowChevron()
            }
            ListRow(EzerIcons.Cube, S.settings.model, S.settings.modelsSub, onClick = onOpenModels, modifier = Modifier.testTag("settings-section-Models")) {
                RowValue(mainModel ?: S.design.settingsNotSet)
                RowChevron()
            }
            val voice = when {
                summaries.callStepsLeft > 0 -> S.settings.callsNeedSteps(count = summaries.callStepsLeft)
                summaries.wakeBlocked -> S.settings.wakeCannotListen
                else -> null
            }
            ListRow(EzerIcons.Wave, S.settings.sectionVoice, S.settings.sectionVoiceSub.takeIf { voice == null }, detail = voice, detailColor = EzerTheme.colors.warn, onClick = { onOpenSection(SettingsPage.VoiceCalls) }, modifier = tag(SettingsPage.VoiceCalls)) {
                RowChevron()
            }
        }

        GroupCard {
            ListRow(EzerIcons.Phone, S.device.settingsPhoneOps, S.settings.phoneOpsSub, first = true, onClick = { onOpenSection(SettingsPage.PhoneOps) }, modifier = tag(SettingsPage.PhoneOps)) {
                val missing = permissions?.takeIf { it.second == ValueTone.Warn && phoneOpsReady(status) }
                if (missing != null) RowValue(missing.first, missing.second) else PhoneOpsPill(status)
                RowChevron()
            }
            ListRow(EzerIcons.Ring, S.design.capsuleSettingsTitle, S.settings.capsuleSub, onClick = { onOpenSection(SettingsPage.Capsule) }, modifier = tag(SettingsPage.Capsule)) {
                if (summaries.capsuleModeLabel.isNotEmpty()) RowValue(summaries.capsuleModeLabel)
                RowChevron()
            }
            val channels = summaries.channelsAsking.takeIf { it.isNotEmpty() }?.let(::channelsNeedYou)
            ListRow(EzerIcons.Link, S.settings.sectionConnections, S.settings.sectionConnectionsSub.takeIf { channels == null }, detail = channels, detailColor = EzerTheme.colors.warn, onClick = { onOpenSection(SettingsPage.Connections) }, modifier = tag(SettingsPage.Connections)) {
                RowChevron()
            }
        }

        GroupCard {
            ListRow(EzerIcons.Shield, S.settings.sectionSafety, S.settings.sectionSafetySub, first = true, onClick = { onOpenSection(SettingsPage.Safety) }, modifier = tag(SettingsPage.Safety)) {
                RowChevron()
            }
            ListRow(EzerIcons.Gear, S.settings.sectionApp, S.settings.sectionAppSub, onClick = { onOpenSection(SettingsPage.App) }, modifier = tag(SettingsPage.App)) {
                if (updateVersion != null) summaries.aboutTrailing?.let { it() }
                RowChevron()
            }
        }
    }
}

private fun phoneOpsReady(status: SystemStatus) = status.sdkInt >= Prerequisites.MIN_SDK &&
    status.builtinShell == BuiltinShellStatus.Running && status.accessibility == AccessibilityState.On

/** Silent while everything works: a badge that is always there says nothing. */
@Composable
private fun PhoneOpsPill(status: SystemStatus) {
    when {
        status.sdkInt < Prerequisites.MIN_SDK -> StatusPill(S.settings.pillUnsupported, PillTone.Neutral)
        phoneOpsReady(status) -> Unit
        else -> StatusPill(S.settings.pillNeedsAttention, PillTone.Warn)
    }
}

@Composable
private fun StatusSummary(check: Prerequisites.Check, onProblem: (Problem) -> Unit) {
    val problem = check.headline ?: return
    val copy = StatusCopy.banner(problem)
    StateCard(
        EzerIcons.Exclaim, copy.title, copy.detail,
        if (problem in check.blockers) TileTone.Bad else TileTone.Warn,
        Modifier.testTag("settings-status"),
    ) {
        EzerButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
    }
}
