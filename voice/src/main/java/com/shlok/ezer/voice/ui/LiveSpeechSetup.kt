package com.shlok.ezer.voice.ui

import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import androidx.compose.foundation.clickable
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.SheetAction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.AsrLanguage
import com.shlok.ezer.voice.BailianProtocol
import com.shlok.ezer.voice.BailianRegion
import com.shlok.ezer.voice.FunAsrProtocol
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.ui.components.ModelIdStyle
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine

data class LiveProbeUi(val testing: Boolean = false, val error: String? = null)

@Composable
fun LiveServiceRow(
    title: String, subtitle: String, selected: Boolean, configured: Boolean, first: Boolean, tag: String,
    onPick: () -> Unit, onOpen: () -> Unit,
) {
    val c = EzerTheme.colors
    RadioRow(
        title, selected = selected, first = first,
        onClick = { if (configured) onPick() else onOpen() },
        subtitle = subtitle,
        trailing = {
            if (configured) {
                Row(
                    Modifier.clip(EzerShapes.Pill).clickable(onClick = onOpen).padding(start = 8.dp, top = 6.dp, bottom = 6.dp).testTag(tag),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(S.voiceEngine.speechLiveEdit, style = EzerType.Value, color = c.ink2)
                    RowChevron()
                }
            } else {
                StatusPill(S.design.settingsNotSet, PillTone.Neutral)
                RowChevron()
            }
        },
    )
}

enum class FunAsrTab { Local, Singapore;
    val region: BailianRegion? get() = when (this) { Local -> null; Singapore -> BailianRegion.Singapore }

    companion object {
        
        fun of(choice: SpeechChoice?): FunAsrTab = when (choice) {
            is SpeechChoice.Bailian -> Singapore
            else -> Local
        }
    }
}

fun funAsrTabName(tab: FunAsrTab): String = when (tab) {
    FunAsrTab.Local -> S.voiceEngine.speechFunasrTabLocal
    FunAsrTab.Singapore -> S.voiceEngine.speechBailianTab(region = S.voiceEngine.speechBailianSingapore)
}

data class FunAsrSaved(
    val url: String? = null,
    val keys: Set<BailianRegion> = emptySet(),
    val models: Map<BailianRegion, String> = emptyMap(),
    val workspaces: Map<BailianRegion, String> = emptyMap(),
    val localLanguage: AsrLanguage = AsrLanguage.Auto,
    val languages: Map<BailianRegion, AsrLanguage> = emptyMap(),
)

data class BailianInput(val key: String, val model: String, val region: BailianRegion, val workspace: String, val language: AsrLanguage = AsrLanguage.Auto)

internal fun asrLanguageName(language: AsrLanguage): String = (when (language) {
        AsrLanguage.Auto -> S.voiceEngine.speechAsrLanguageAuto
        AsrLanguage.Chinese -> S.voiceEngine.speechAsrLanguageZh
        AsrLanguage.English -> S.voiceEngine.speechAsrLanguageEn
        AsrLanguage.Japanese -> S.voiceEngine.speechAsrLanguageJa
        AsrLanguage.Cantonese -> S.voiceEngine.speechAsrLanguageYue
        AsrLanguage.Korean -> S.voiceEngine.speechAsrLanguageKo
    })

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun LanguagePicker(selected: AsrLanguage, onSelect: (AsrLanguage) -> Unit) {
    GroupLabel(S.voiceEngine.speechAsrLanguage)
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().testTag("speech-asr-language"),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
        AsrLanguage.entries.forEach { l -> SelectChip(asrLanguageName(l), l == selected, { onSelect(l) }) }
    }
}

@Composable
internal fun AsrLanguageRow(selected: AsrLanguage, onSelect: (AsrLanguage) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val title = S.voiceEngine.speechAsrLanguage
    ListRow(null, title, onClick = { picking = true }, modifier = Modifier.testTag("asr-language-row")) {
        RowValue(asrLanguageName(selected))
        RowChevron()
    }
    if (picking) {
        ActionSheet(
            title = title,
            actions = AsrLanguage.entries.map { l ->
                SheetAction(asrLanguageName(l), icon = if (l == selected) EzerIcons.Check else null) { onSelect(l) }
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
fun FunAsrSetupPage(
    start: FunAsrTab, saved: FunAsrSaved, probe: LiveProbeUi,
    onTab: () -> Unit,
    onSaveLocal: (url: String, language: AsrLanguage) -> Unit,
    onSaveBailian: (BailianInput) -> Unit,
    onClearBailian: (BailianRegion) -> Unit,
    onBack: () -> Unit,
) {
    var tab by remember { mutableStateOf(start) }
    Page(S.voiceEngine.speechFunasrService, onBack) {
        SegmentedControl(
            FunAsrTab.entries.map(::funAsrTabName), tab.ordinal,
            onSelect = { tab = FunAsrTab.entries[it]; onTab() },
            Modifier.padding(top = 4.dp, bottom = 8.dp).testTag("speech-funasr-tabs"),
        )
        when (val region = tab.region) {
            null -> LocalFunAsr(saved.url, saved.localLanguage, probe, onSaveLocal)
            else -> androidx.compose.runtime.key(region) {
                BailianFunAsr(
                    region, region in saved.keys, saved.models[region] ?: BailianProtocol.DEFAULT_MODEL, saved.workspaces[region].orEmpty(),
                    saved.languages[region] ?: AsrLanguage.Auto,
                    probe, onSaveBailian, onClearBailian,
                )
            }
        }
    }
}

@Composable
private fun LocalFunAsr(savedUrl: String?, savedLanguage: AsrLanguage, probe: LiveProbeUi, onSave: (String, AsrLanguage) -> Unit) {
    val c = EzerTheme.colors
    var address by remember { mutableStateOf(savedUrl.orEmpty()) }
    var language by remember { mutableStateOf(savedLanguage) }
    val url = FunAsrProtocol.normalize(address)
    PageIntro(S.voiceEngine.speechFunasrSetupHint)
    val context = androidx.compose.ui.platform.LocalContext.current
    Text(
        S.voiceEngine.speechFunasrDeployGuide,
        Modifier.clip(EzerShapes.Pill).clickable { runCatching { com.shlok.ezer.ui.openInBrowser(context, FunAsrProtocol.DEPLOY_GUIDE) } }
            .padding(vertical = 6.dp).testTag("speech-funasr-guide"),
        style = EzerType.Body, color = c.ink,
    )
    GroupLabel(S.voiceEngine.speechFunasrServer)
    val serverNote = when {
        address.isNotBlank() && url == null -> S.voiceEngine.speechFunasrInvalid
        url != null && url != address.trim() -> url
        else -> null
    }
    GroupCard(
        note = serverNote,
        noteColor = if (address.isNotBlank() && url == null) c.bad else Color.Unspecified,
    ) {
        InputRow(
            S.voiceEngine.speechFunasrAddress, address, { address = it }, S.voiceEngine.speechFunasrEnterAddress,
            first = true, keyboard = KeyboardType.Uri, labelWidth = 84.dp, modifier = Modifier.testTag("speech-funasr-address"),
        )
    }
    LanguagePicker(language) { language = it }
    FooterNote(S.voiceEngine.speechFunasrPrivacy, Modifier.padding(top = 8.dp))
    EzerButton(
        if (probe.testing) S.voiceEngine.speechLiveTesting else S.voiceEngine.speechLiveSave,
        onClick = { url?.let { onSave(it, language) } },
        Modifier.fillMaxWidth().padding(top = 8.dp).testTag("speech-funasr-save"),
        enabled = url != null && !probe.testing,
    )
    probe.error?.let { FooterNote(it, Modifier.padding(top = 8.dp).testTag("speech-live-failed"), color = c.bad) }
}

@Composable
private fun BailianFunAsr(
    region: BailianRegion, configured: Boolean, savedModel: String, savedWorkspace: String, savedLanguage: AsrLanguage, probe: LiveProbeUi,
    onSave: (BailianInput) -> Unit, onClear: (BailianRegion) -> Unit,
) {
    val c = EzerTheme.colors
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(savedModel) }
    var workspaceText by remember { mutableStateOf(savedWorkspace) }
    var language by remember { mutableStateOf(savedLanguage) }
    val workspace = BailianProtocol.workspace(workspaceText)
    val modelOk = BailianProtocol.validModel(model)
    PageIntro(S.voiceEngine.speechBailianSetupHint)
    GroupLabel(S.voiceEngine.speechLiveCredentials)
    val bailianNote = when {
        workspace == null -> S.voiceEngine.speechBailianWorkspaceInvalid
        workspace.isEmpty() -> S.voiceEngine.speechBailianWorkspaceNote
        else -> region.endpoint(workspace).removeSuffix("/api-ws/v1/inference")
    }
    GroupCard(note = bailianNote, noteColor = if (workspace == null) c.bad else Color.Unspecified) {
        InputRow(
            "API Key", key, { key = it },
            if (configured) S.voiceEngine.speechBailianKeepKey else S.voiceEngine.speechBailianEnterKey,
            first = true, secret = true, labelWidth = 116.dp, modifier = Modifier.testTag("speech-bailian-key"),
        )
        InputRow(
            S.voiceEngine.speechBailianWorkspace, workspaceText, { workspaceText = it }, S.voiceEngine.speechBailianWorkspaceHint,
            labelWidth = 116.dp, modifier = Modifier.testTag("speech-bailian-workspace"),
        )
    }
    GroupLabel(S.voiceEngine.speechBailianModelLabel)
    GroupCard {
        val listed = BailianProtocol.MODELS
        listed.forEachIndexed { i, id ->
            RadioRow(id, selected = model == id, first = i == 0, onClick = { model = id }, titleStyle = ModelIdStyle)
        }
        InputRow(
            S.voiceEngine.speechBailianOtherModel, if (model in listed) "" else model,
            { model = it.trim().ifEmpty { BailianProtocol.DEFAULT_MODEL } }, BailianProtocol.DEFAULT_MODEL, labelWidth = 116.dp,
        )
    }
    LanguagePicker(language) { language = it }
    FooterNote(S.voiceEngine.speechBailianPrivacy, Modifier.padding(top = 8.dp))
    EzerButton(
        if (probe.testing) S.voiceEngine.speechLiveTesting else S.voiceEngine.speechLiveSave,
        onClick = { workspace?.let { onSave(BailianInput(key.trim(), model.trim(), region, it, language)) }; key = "" },
        Modifier.fillMaxWidth().padding(top = 8.dp).testTag("speech-bailian-save"),
        enabled = !probe.testing && modelOk && workspace != null && (key.isNotBlank() || configured),
    )
    probe.error?.let { FooterNote(it, Modifier.padding(top = 8.dp).testTag("speech-live-failed"), color = c.bad) }
    if (configured) {
        val ask = rememberAsk()
        Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
            Text(
                S.voiceEngine.speechBailianRemove,
                Modifier.clip(EzerShapes.Pill).clickable(onClick = {
                    ask(Question(S.voiceEngine.speechBailianRemoveTitle, S.voiceEngine.speechBailianRemoveBody, S.voiceEngine.speechBailianRemoveYes)) { onClear(region) }
                }).padding(horizontal = EzerTheme.rowInset, vertical = 12.dp)
                    .testTag("speech-bailian-remove"),
                style = EzerType.Body, color = c.bad,
            )
        }
    }
}
