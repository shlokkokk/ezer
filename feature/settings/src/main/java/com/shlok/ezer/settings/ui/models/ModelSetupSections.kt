package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.feature.settings.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ModelContextSettings
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.settings.VoiceChoice
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@Composable
internal fun ProvidersSection(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = EzerTheme.colors
    if (ui.providers.isEmpty()) {
        actions.directory?.let { VendorDirectoryContent(AddedVendors(ui.providers, null, null), VendorFilter.All, it) }
        return
    }
    GroupCard {
        ui.providers.forEachIndexed { i, p ->
            val line = if (ui.signedOut(p)) ModelsCopy.CHATGPT_SIGNED_OUT else ModelsCopy.providerLine(p, ui.listing[p.id], ui.rolesOf(p))
            val warning = ModelsCopy.UNVERIFIED.takeIf {
                ui.unverified(p).isNotEmpty() || (ui.untested(p) && ui.rolesOf(p).isNotEmpty())
            }
            ProviderRow(p, line, first = i == 0, warning = warning) { actions.openProvider(p.id) }
        }
        ListRow(
            EzerIcons.Plus, ModelsCopy.ADD_PROVIDER, titleColor = c.ink, tone = TileTone.Accent,
            onClick = { actions.openDirectory(VendorFilter.Chat) }, modifier = Modifier.testTag("vendor-add"),
        )
    }
    ProbeNote(ui, actions)
    FooterNote(ModelsCopy.KEY_NOTE)
}

@Composable
internal fun ProbeNote(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = EzerTheme.colors
    if (ui.form.test == ListState.Running && !ui.formOpen && ui.providers.isNotEmpty()) {
        FooterNote(ModelSetupCopy.TESTING, Modifier.testTag("setup-probe-running"))
    }
    ui.probeNote?.let { FooterNote(it, Modifier.testTag("setup-probe-note"), color = c.warn) }
    if (ui.pickToProbe != null && !ui.roles.hasMain) {
        Text(
            ModelSetupCopy.PICK_MAIN,
            Modifier.padding(start = 16.dp, bottom = 12.dp).clickable { actions.pickRole(ModelRole.Main) }.testTag("setup-pick-main").padding(vertical = 4.dp),
            style = EzerType.Label, color = c.ink,
        )
    }
}

internal val PAGE_ROLES = listOf(ModelRole.Main, ModelRole.Vision)

@Composable
internal fun RolesSection(ui: ModelSetupUi, onPick: (ModelRole) -> Unit,
    onVoice: (() -> Unit)? = null, voiceChoice: VoiceChoice? = null,
) {
    GroupCard {
        PAGE_ROLES.forEachIndexed { i, role ->
            RoleCard(ModelsCopy.roleIcon(role), ModelsCopy.roleLabel(role), ModelsCopy.roleLine(ui, role), first = i == 0, tag = "role-${role.name.lowercase()}") {
                onPick(role)
            }
        }
        if (onVoice != null) {
            RoleCard(
                ModelsCopy.VOICE_ICON, stringResource(R.string.role_voice), ModelsCopy.voiceLine(ui.providers, voiceChoice),
                tag = "role-voice", onClick = onVoice,
            )
        }
    }
}

@Composable
internal fun AdvancedModelsContent(ui: ModelSetupUi, actions: ModelSetupActions) {
    GroupLabel(stringResource(R.string.models_advanced_run))
    GroupCard {
        val light = ModelRole.Light
        RoleCard(ModelsCopy.roleIcon(light), ModelsCopy.roleLabel(light), ModelsCopy.roleLine(ui, light), first = true, tag = "role-light") {
            actions.pickRole(light)
        }
        for (role in ModelRole.entries) ReasoningRow(ui, role, first = false) { actions.setReasoningEffort(role, it) }
        for (role in ModelRole.entries) ModelContextRow(ui, role, first = false, actions.setModelContext)
    }
    GroupLabel(stringResource(R.string.models_advanced_failover))
    GroupCard {
        val anyFallback = ModelRole.entries.any { ui.roles.fallbacks(it).isNotEmpty() }
        ListRow(ModelsCopy.FALLBACK_ICON, stringResource(R.string.models_fallbacks), first = true, onClick = actions.openFallbacks,
            modifier = Modifier.testTag("models-fallbacks")) {
            RowValue(if (anyFallback) stringResource(DesignR.string.state_on) else ModelsCopy.UNSET)
            RowChevron()
        }
        ListRow(EzerIcons.Copy, ModelsCopy.GROUPS, onClick = actions.openGroups) { RowChevron() }
    }
    actions.openDecision?.let { openDecision ->
        GroupLabel(stringResource(R.string.settings_advanced_other))
        GroupCard {
            val context = androidx.compose.ui.platform.LocalContext.current
            val decision by remember { com.shlok.ezer.settings.DecisionSettings.get(context) }.state.collectAsStateWithLifecycle()
            ListRow(EzerIcons.Route, stringResource(R.string.models_decision), first = true, onClick = openDecision,
                modifier = Modifier.testTag("models-decision")) {
                RowValue(stringResource(if (decision.enabled) DesignR.string.state_on else R.string.state_turned_off))
                RowChevron()
            }
        }
    }
    FooterNote(stringResource(R.string.models_advanced_note))
}

@Composable
internal fun WebSearchSection(onOpen: (() -> Unit)?) {
    if (onOpen == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val config by androidx.compose.runtime.produceState<com.shlok.ezer.settings.WebSearchConfig?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shlok.ezer.settings.WebSearchSettings.get(context).get()
        }
    }
    GroupLabel(stringResource(R.string.models_group_web))
    GroupCard {
        ListRow(EzerIcons.Search, stringResource(R.string.web_search_title), first = true, onClick = onOpen,
            modifier = Modifier.testTag("models-web-search")) {
            config?.let { RowValue(com.shlok.ezer.settings.ui.WebSearchCopy.value(it)) }
            RowChevron()
        }
    }
}

@Composable
internal fun SpeechSection(ui: ModelSetupUi, onSpeech: (() -> Unit)?) {
    if (onSpeech == null) return
    GroupCard {
        ListRow(ModelsCopy.SPEECH_ICON, stringResource(R.string.role_speech), first = true, onClick = onSpeech) {
            RowValue(ModelsCopy.speechLine(ui).title)
            RowChevron()
        }
    }
}

@Composable
internal fun GenerateSection(onImage: (() -> Unit)?, onVideo: (() -> Unit)?) {
    if (onImage == null && onVideo == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    GroupLabel(stringResource(R.string.models_group_generate))
    GroupCard {
        if (onImage != null) {
            val state by remember { com.shlok.ezer.settings.ImageModelSettings.get(context) }.state.collectAsStateWithLifecycle()
            ListRow(ModelsCopy.IMAGE_ICON, stringResource(R.string.role_image), first = true, onClick = onImage) {
                RowValue(ModelsCopy.mediaModelValue(state.choice?.model))
                RowChevron()
            }
        }
        if (onVideo != null) {
            val state by remember { com.shlok.ezer.settings.VideoSettings.get(context) }.state.collectAsStateWithLifecycle()
            ListRow(ModelsCopy.VIDEO_ICON, stringResource(R.string.role_video), first = onImage == null, onClick = onVideo) {
                RowValue(ModelsCopy.mediaModelValue(state.choice?.model))
                RowChevron()
            }
        }
    }
}

@Composable
internal fun VoiceCatalogSection(onOpenVoiceCatalog: (() -> Unit)?) {
    if (onOpenVoiceCatalog == null) return
    GroupCard {
        ListRow(
            ModelsCopy.VOICE_ICON, stringResource(R.string.models_voice_catalog),
            first = true, onClick = onOpenVoiceCatalog,
        ) { RowChevron() }
    }
}
