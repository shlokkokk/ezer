package com.shlok.ezer.settings.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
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
    onOpenSearchResult: (SettingsDestination) -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    val check = Prerequisites.check(status, hasMainModel = mainModel != null)
    if (searchQuery.isNotEmpty()) BackHandler { onSearchQuery("") }
    PageScaffold(S.design.settingsTitle, onBack, scrollState = scrollState, viewportModifier = Modifier.imePadding()) {
        SettingsSearchBar(searchQuery, onSearchQuery)
        Spacer(Modifier.height(12.dp))
        if (searchQuery.isNotBlank()) {
            SettingsSearchResults(searchQuery, remember(searchAvailable) { SettingsSearchIndex.available(searchAvailable) }, onOpenSearchResult)
            return@PageScaffold
        }

        StatusSummary(check, onProblem)

        fun tag(page: SettingsPage) = Modifier.testTag("settings-section-${page.name}")
        GroupCard {
            ListRow(EzerIcons.Person, S.settings.sectionAssistant, first = true, onClick = { onOpenSection(SettingsPage.Assistant) }, modifier = tag(SettingsPage.Assistant)) {
                RowChevron()
            }
            ListRow(EzerIcons.Cube, S.settings.model, onClick = onOpenModels, modifier = Modifier.testTag("settings-section-Models")) {
                RowValue(mainModel ?: S.design.settingsNotSet)
                RowChevron()
            }
            ListRow(EzerIcons.Wave, S.settings.sectionVoice, onClick = { onOpenSection(SettingsPage.VoiceCalls) }, modifier = tag(SettingsPage.VoiceCalls)) {
                RowChevron()
            }
        }

        SectionGap()
        GroupCard {
            ListRow(EzerIcons.Phone, S.device.settingsPhoneOps, first = true, onClick = { onOpenSection(SettingsPage.PhoneOps) }, modifier = tag(SettingsPage.PhoneOps)) {
                val missing = permissions?.takeIf { it.second == ValueTone.Warn && phoneOpsReady(status) }
                if (missing != null) RowValue(missing.first, missing.second) else PhoneOpsPill(status)
                RowChevron()
            }
            ListRow(EzerIcons.Ring, S.design.capsuleSettingsTitle, onClick = { onOpenSection(SettingsPage.Capsule) }, modifier = tag(SettingsPage.Capsule)) {
                if (summaries.capsuleModeLabel.isNotEmpty()) RowValue(summaries.capsuleModeLabel)
                RowChevron()
            }
            ListRow(EzerIcons.Link, S.settings.sectionConnections, onClick = { onOpenSection(SettingsPage.Connections) }, modifier = tag(SettingsPage.Connections)) {
                RowChevron()
            }
        }

        SectionGap()
        GroupCard {
            ListRow(EzerIcons.Shield, S.settings.sectionSafety, first = true, onClick = { onOpenSection(SettingsPage.Safety) }, modifier = tag(SettingsPage.Safety)) {
                RowChevron()
            }
            ListRow(EzerIcons.Gear, S.settings.sectionApp, onClick = { onOpenSection(SettingsPage.App) }, modifier = tag(SettingsPage.App)) {
                if (updateVersion != null) summaries.aboutTrailing?.let { it() }
                RowChevron()
            }
        }
    }
}

@Composable
internal fun SectionGap() = Spacer(Modifier.height(12.dp))

private fun phoneOpsReady(status: SystemStatus) = status.sdkInt >= Prerequisites.MIN_SDK &&
    status.builtinShell == BuiltinShellStatus.Running && status.accessibility == AccessibilityState.On

@Composable
private fun PhoneOpsPill(status: SystemStatus) {
    when {
        status.sdkInt < Prerequisites.MIN_SDK -> StatusPill(S.settings.pillUnsupported, PillTone.Neutral)
        phoneOpsReady(status) -> StatusPill(S.settings.pillAvailable, PillTone.Ok)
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
