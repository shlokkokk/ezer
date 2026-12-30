package com.shlok.ezer.settings.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.ModelOption
import com.shlok.ezer.settings.ModelOptions
import com.shlok.ezer.settings.ProviderKeySites
import com.shlok.ezer.settings.Vendor
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.openInSystemBrowser
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

internal class VendorFormActions(
    val useCustomUrl: () -> Unit,
    
    val testAndSave: () -> Unit,
    
    val done: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VendorKeyForm(ui: ModelSetupUi, actions: ModelSetupActions, presets: List<String>, vendor: Vendor?, more: VendorFormActions) {
    ui.saved?.let { saved -> return VendorSaved(ui, saved, more.done) }
    val c = EzerTheme.colors
    val f = ui.form
    var confirmUntested by remember { mutableStateOf(false) }
    val customUrlChip = vendor != null && presets.none { AddForm.presetFor(it).let { p -> p.selfHosted || p.urlEditable } }
    if (presets.size > 1 || customUrlChip) FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        presets.forEach { label ->
            SelectChip(label, f.preset == label && !f.customUrl, { actions.selectPreset(label) }, Modifier.testTag("preset-$label"))
        }
        if (customUrlChip) SelectChip(S.settings.vendorCustomUrl, f.customUrl, more.useCustomUrl, Modifier.testTag("preset-custom-url"))
    }
    val hint = when {
        f.customUrl -> S.settings.vendorCustomUrlHint
        f.isCustom -> S.settings.vendorCustomSub
        vendor == null || f.isSelfHosted -> null
        f.preset == vendor.presets.first() -> abilityLine(vendor.abilities.filter(vendor::sharesKey))
        else -> abilityLine(listOf(Ability.Chat))
    }
    hint?.let { Text(it, Modifier.padding(top = if (presets.size > 1 || customUrlChip) 0.dp else 4.dp, bottom = 10.dp).testTag("vendor-hint"), style = EzerType.Caption, color = c.ink2) }
    val context = LocalContext.current
    val keyUrl = vendor?.keyUrl ?: ProviderKeySites.forBaseUrl(if (f.urlEditable) f.baseUrl else AddForm.presetFor(f.preset).baseUrl)
    // Someone without a key has to get one first.
    keyUrl?.let { url ->
        EzerButton(
            ModelSetupCopy.KEY_WEBSITE + " ↗", { openInSystemBrowser(context, url) },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("setup-key-website"), kind = ButtonKind.Tonal, size = ButtonSize.Medium, maxLines = 3,
        )
    }
    val fixedAddress = !f.isCloudflare && !f.urlEditable
    GroupCard {
        if (f.isCustom) KindRow(f, actions.setKind)
        when {
            f.isCloudflare -> AccountIdField(f, actions.setAccountId)
            f.urlEditable -> InputRow(
                ModelSetupCopy.BASE_URL, f.baseUrl, actions.setBaseUrl, "https://…", first = !f.isCustom,
                keyboard = KeyboardType.Uri, modifier = Modifier.testTag("setup-base-url"),
            )
        }
        ApiKeyField(f, actions.setApiKey, topHairline = !fixedAddress, keySite = false)
        if (f.isCustom) {
            InputRow(
                ModelSetupCopy.NAME, f.name, actions.setName,
                if (f.urlProblem == null) f.defaultName else ModelSetupCopy.NAME_HINT,
                modifier = Modifier.testTag("setup-name"),
            )
        } else {
            InputRow(
                S.settings.providerNicknameLabel, f.nickname, actions.setNickname,
                S.settings.providerNicknameHint, modifier = Modifier.testTag("setup-nickname"),
            )
        }
        if (f.showModel) {
            InputRow(
                ModelSetupCopy.MODEL_NAME, f.model, actions.setModel, ModelSetupCopy.modelExample(f.exampleKind),
                keyboard = KeyboardType.Uri, modifier = Modifier.testTag("setup-model"),
            )
        }
        if (fixedAddress) {
            Hairline()
            Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp)) {
                Text(ModelSetupCopy.BASE_URL, style = EzerType.Body, color = c.ink)
                Text(
                    f.baseUrl, Modifier.padding(top = 4.dp).testTag("vendor-base-url"),
                    style = EzerType.Caption, color = c.ink2,
                )
            }
        }
    }
    f.urlProblem?.takeIf { f.urlEditable && f.baseUrl.isNotBlank() }?.let { FooterNote(it, color = c.bad) }
    f.suggestedPreset?.let { preset -> PresetSuggestion(f, preset.label) { actions.selectPreset(preset.label) } }
    if (f.isSelfHosted) FooterNote(ModelSetupCopy.SELF_HOSTED_NOTE, Modifier.testTag("setup-self-hosted"))
    f.unencryptedWarning?.let { FooterNote(it, Modifier.testTag("setup-url-unencrypted"), color = c.warn) }
    if (f.noList) FooterNote(S.settings.modelNoCatalogNote, Modifier.testTag("setup-no-list"))
    if (f.manual && !f.noList) FooterNote(S.settings.modelManualCatalogNote, Modifier.testTag("setup-manual-note"))
    val running = f.test == ListState.Running
    EzerButton(
        if (running) ModelSetupCopy.TESTING else ModelSetupCopy.TEST_AND_SAVE,
        more.testAndSave, Modifier.fillMaxWidth().testTag("setup-test"),
        kind = ButtonKind.Primary, size = ButtonSize.Medium, enabled = f.canTest,
    )
    if (running) TestSteps(f.progress) else if (f.test !is ListState.Failed) {
        Text(
            S.settings.vendorTestReadsAll, Modifier.fillMaxWidth().padding(top = 8.dp),
            style = EzerType.Caption, color = c.ink3,
        )
    }
    (f.test as? ListState.Failed)?.let { failed ->
        Text(
            ModelSetupCopy.failed(failed.message), Modifier.padding(top = 10.dp).testTag("setup-test-failed"),
            style = EzerType.Caption, color = c.bad,
        )
        EzerButton(
            ModelSetupCopy.SAVE_UNTESTED, { confirmUntested = true },
            Modifier.fillMaxWidth().padding(top = 8.dp).testTag("setup-save-untested"),
            kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = f.canSaveUntested,
        )
    }
    // For a provider that does not list the model one wants.
    if (!f.noList && !running) GroupCard(Modifier.padding(top = 16.dp)) {
        ListRow(null, S.settings.modelManualOn, S.settings.modelManualSub, first = true) {
            EzerSwitch(f.manual, actions.setManual, Modifier.testTag("setup-manual-model"))
        }
    }
    if (confirmUntested) EzerDialog(
        onDismissRequest = { confirmUntested = false },
        title = { Text(ModelSetupCopy.SAVE_UNTESTED_TITLE) },
        text = { Text(ModelSetupCopy.SAVE_UNTESTED_BODY) },
        confirmButton = { TextButton({ confirmUntested = false; actions.saveUntested() }) { Text(ModelSetupCopy.SAVE_UNTESTED_CONFIRM) } },
        dismissButton = { TextButton({ confirmUntested = false }) { Text(S.design.cancel) } },
    )
}

@Composable
private fun TestSteps(p: TestProgress?) {
    val c = EzerTheme.colors
    val lines = buildList {
        val listed = p?.listed
        add(
            when {
                p == null || listed == null -> false to S.settings.vendorStepListing
                p.fromCatalog -> true to S.settings.vendorStepCatalog(count = listed)
                else -> true to S.settings.vendorStepListed(count = listed)
            }
        )
        p?.trying?.let { add(false to S.settings.vendorStepTrying(model = it)) }
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 14.dp).testTag("vendor-steps"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        lines.forEach { (done, line) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    if (done) DrawnCheck(c.ok, Modifier.size(20.dp)) else CircularProgressIndicator(Modifier.size(16.dp), color = c.ink, strokeWidth = 2.dp)
                }
                Text(line, Modifier.weight(1f), style = EzerType.Caption, color = c.ink2)
            }
        }
    }
}

@Composable
private fun VendorSaved(ui: ModelSetupUi, saved: SavedProvider, done: () -> Unit) {
    val c = EzerTheme.colors
    val p = ui.providers.firstOrNull { it.id == saved.id } ?: return
    val all = remember(p, ui.configs) { ModelOptions.ofProvider(p, ui.configs) }
    val (other, chat) = all.partition { ModelOptions.looksNonChat(it) }
    GroupCard(Modifier.testTag("vendor-saved")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp)) {
            Text(S.settings.vendorSavedTitle(count = all.size), style = EzerType.Body, fontWeight = FontWeight.SemiBold, color = c.ink)
            if (saved.fromCatalog) {
                Text(S.settings.vendorSavedCatalog, Modifier.padding(top = 4.dp), style = EzerType.Caption, color = c.ink2)
            }
            val main = ui.configFor(ModelRole.Main)?.takeIf { it.providerId == p.id }?.model
            val line = main?.let { S.settings.vendorSavedMain(model = it) } ?: ui.probeNote
            line?.let { Text(it, Modifier.padding(top = 4.dp).testTag("vendor-saved-main"), style = EzerType.Caption, color = c.ink2) }
        }
    }
    SavedGroup(S.settings.vendorGroupChat(count = chat.size), chat, ui, p.id, "vendor-chat")
    SavedGroup(S.settings.vendorGroupOther(count = other.size), other, ui, p.id, "vendor-other")
    EzerButton(
        S.device.done, done, Modifier.fillMaxWidth().padding(top = 8.dp).testTag("vendor-done"),
        kind = ButtonKind.Primary, size = ButtonSize.Medium,
    )
}

@Composable
private fun SavedGroup(title: String, list: List<ModelOption>, ui: ModelSetupUi, providerId: String, tag: String) {
    if (list.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    GroupLabel(title, Modifier.padding(top = 8.dp))
    GroupCard(Modifier.testTag(tag)) {
        val shown = if (open) list else list.take(SAVED_PREVIEW)
        shown.forEachIndexed { i, o -> ModelListRow(o, ui.rolesOf(providerId, o.id), first = i == 0, onClick = null) }
        if (!open && list.size > SAVED_PREVIEW) {
            ListRow(null, ModelsCopy.viewAll(list.size), onClick = { open = true }, modifier = Modifier.testTag("$tag-all"))
        }
    }
}

private const val SAVED_PREVIEW = 5
