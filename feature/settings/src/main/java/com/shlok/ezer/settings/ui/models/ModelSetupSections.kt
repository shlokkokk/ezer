package com.shlok.ezer.settings.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Link
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@Composable
internal fun ProvidersSection(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = EzerTheme.colors
    if (ui.providers.isEmpty()) {
        actions.directory?.let { VendorDirectoryContent(AddedVendors(ui.providers, null, null), VendorFilter.Chat, it, firstVisit = true) }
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
        Link(ModelSetupCopy.PICK_MAIN, { actions.pickRole(ModelRole.Main) }, Modifier.padding(start = 8.dp, bottom = 8.dp).testTag("setup-pick-main"))
    }
}

/** Says that the hard part is over, with the model that was picked. */
@Composable
internal fun ReadyCard(ui: ModelSetupUi) {
    val model = ui.configFor(ModelRole.Main)?.model ?: return
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = 16.dp).background(c.ink, EzerShapes.Card).padding(horizontal = EzerTheme.rowInset, vertical = 20.dp)
            .semantics(mergeDescendants = true) {}.testTag("setup-model-ready"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DrawnCheck(c.surface, Modifier.size(28.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(S.settings.modelSetupReady, style = EzerType.BodyStrong, color = c.surface)
            Text(S.settings.vendorSavedMain(model = model), style = EzerType.Caption, color = c.surface.copy(alpha = 0.78f))
        }
    }
}

/** The models a new user has to know about. */
internal val PAGE_ROLES = listOf(ModelRole.Main, ModelRole.Vision)

@Composable
internal fun RolesSection(ui: ModelSetupUi, onOpen: (ModelRole) -> Unit, roles: List<ModelRole> = PAGE_ROLES) {
    GroupCard {
        roles.forEachIndexed { i, role ->
            RoleCard(
                ModelsCopy.roleIcon(role), ModelsCopy.roleLabel(role), ModelsCopy.roleLine(ui, role), first = i == 0,
                tag = "role-${role.name.lowercase()}", backups = if (ui.roles[role] is RoleChoice.Model) ui.roles.fallbacks(role).size else 0,
            ) { onOpen(role) }
        }
    }
}

@Composable
internal fun MoreModelsSection(ui: ModelSetupUi, actions: ModelSetupActions) {
    GroupLabel(S.settings.modelsGroupMore)
    GroupCard {
        ListRow(EzerIcons.Copy, ModelsCopy.GROUPS, S.settings.modelsGroupsSub, first = true, onClick = actions.openGroups, modifier = Modifier.testTag("models-groups")) {
            if (ui.groups.isNotEmpty()) RowValue("${ui.groups.size}")
            RowChevron()
        }
        actions.openDecision?.let { openDecision ->
            val context = androidx.compose.ui.platform.LocalContext.current
            val decision by remember { com.shlok.ezer.settings.DecisionSettings.get(context) }.state.collectAsStateWithLifecycle()
            ListRow(EzerIcons.Route, S.settings.modelsDecision, S.settings.modelsDecisionSub, onClick = openDecision, modifier = Modifier.testTag("models-decision")) {
                RowValue(if (decision.enabled) S.design.stateOn else S.settings.stateTurnedOff)
                RowChevron()
            }
        }
        actions.openCompare?.let { ListRow(EzerIcons.Chart, S.settings.compareTitle, S.settings.compareSub, onClick = it, modifier = Modifier.testTag("models-compare")) { RowChevron() } }
    }
}

@Composable
private fun WebSearchRow(first: Boolean, onOpen: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val config by androidx.compose.runtime.produceState<com.shlok.ezer.settings.WebSearchConfig?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shlok.ezer.settings.WebSearchSettings.get(context).get()
        }
    }
    ListRow(EzerIcons.Search, S.settings.webSearchTitle, first = first, onClick = onOpen, modifier = Modifier.testTag("models-web-search")) {
        config?.let { RowValue(com.shlok.ezer.settings.ui.WebSearchCopy.value(it)) }
        RowChevron()
    }
}

@Composable
internal fun CreateAndSearchSection(onImage: (() -> Unit)?, onVideo: (() -> Unit)?, onWebSearch: (() -> Unit)?) {
    if (onImage == null && onVideo == null && onWebSearch == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    GroupLabel(S.settings.modelsGroupGenerate)
    GroupCard {
        if (onImage != null) {
            val state by remember { com.shlok.ezer.settings.ImageModelSettings.get(context) }.state.collectAsStateWithLifecycle()
            ListRow(ModelsCopy.IMAGE_ICON, S.settings.roleImage, first = true, onClick = onImage) {
                RowValue(ModelsCopy.mediaModelValue(state.choice?.model))
                RowChevron()
            }
        }
        if (onVideo != null) {
            val state by remember { com.shlok.ezer.settings.VideoSettings.get(context) }.state.collectAsStateWithLifecycle()
            ListRow(ModelsCopy.VIDEO_ICON, S.settings.roleVideo, first = onImage == null, onClick = onVideo) {
                RowValue(ModelsCopy.mediaModelValue(state.choice?.model))
                RowChevron()
            }
        }
        if (onWebSearch != null) WebSearchRow(first = onImage == null && onVideo == null, onWebSearch)
    }
}
