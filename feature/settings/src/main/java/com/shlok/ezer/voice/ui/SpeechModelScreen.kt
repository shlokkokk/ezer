package com.shlok.ezer.voice.ui

import com.shlok.ezer.design.R as DesignR
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerType
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.voice.R as VoiceR
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.providerLabel
import com.shlok.ezer.ui.components.CapabilityTag
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.SpeechOptions
import com.shlok.ezer.voice.SystemSpeech
import com.shlok.ezer.voice.BailianProtocol
import com.shlok.ezer.voice.BailianRegion
import com.shlok.ezer.voice.FunAsrProtocol
import com.shlok.ezer.voice.LiveAsrTransport
import com.shlok.ezer.voice.probeLiveAsr
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.model.VoiceCapability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.settings.ui.models.ListState
import com.shlok.ezer.settings.ui.models.ManualModel
import com.shlok.ezer.ui.components.ModelIdStyle
import com.shlok.ezer.settings.ui.models.ModelSetupCopy
import com.shlok.ezer.settings.ui.models.ModelSetupUi
import com.shlok.ezer.settings.ui.models.ModelSetupViewModel
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.settings.ui.models.clearSpeechProbe
import com.shlok.ezer.settings.ui.models.ensureListed
import com.shlok.ezer.settings.ui.models.pick
import com.shlok.ezer.settings.ui.models.pickSpeech
import com.shlok.ezer.settings.ui.models.pickSpeechModel
import com.shlok.ezer.settings.ui.models.pickSttModel

class SpeechPickActions(
    
    val pick: (SpeechChoice) -> Unit = {},
    
    val pickRef: (VoiceModelRef) -> Unit = {},
    
    val pickModel: (String, String) -> Unit = { _, _ -> },
    
    val openFunAsr: () -> Unit = {},
    
    val useFunAsr: () -> Unit = {},
)

@Composable
fun SpeechModelScreen(
    store: ProviderStore, onBack: () -> Unit, onOpenVoicePacks: (() -> Unit)? = null,
    onAsk: (com.shlok.ezer.settings.ui.models.VendorDirectoryRequest.Ask) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val settings = (context.applicationContext as? com.shlok.ezer.voice.SpeechSettings.Owner)?.speech
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    fun funAsrSaved() = settings?.let { s ->
        FunAsrSaved(
            s.funAsrUrl, BailianRegion.entries.filter(s::hasBailianKey).toSet(),
            BailianRegion.entries.associateWith(s::bailianModel), BailianRegion.entries.associateWith(s::bailianWorkspace),
            s.funAsrLanguage, BailianRegion.entries.associateWith(s::bailianLanguage),
        )
    } ?: FunAsrSaved()
    var funAsrSaved by remember { mutableStateOf(funAsrSaved()) }
    var funAsrLast by remember { mutableStateOf(settings?.lastLive) }
    var funAsrOpen by remember { mutableStateOf(false) }
    var liveProbe by remember { mutableStateOf(LiveProbeUi()) }
    fun probeThen(protocol: com.shlok.ezer.voice.LiveAsrProtocol, url: String, headers: Map<String, String>, save: () -> Unit) {
        if (liveProbe.testing) return
        liveProbe = LiveProbeUi(testing = true)
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching { probeLiveAsr(protocol, { LiveAsrTransport().connect(url, headers) }) }.exceptionOrNull()
            }
            liveProbe = if (error == null) {
                runCatching(save).exceptionOrNull()?.let { LiveProbeUi(error = tr(R.string.speech_live_save_failed)) } ?: LiveProbeUi()
            } else LiveProbeUi(error = SpeechOptions.probeFailure(error))
        }
    }
    val vm = remember {
        ModelSetupViewModel(
            store, scope,
            speech = settings,
            systemSpeech = {
                val silent = settings?.systemSilent?.value ?: false
                SystemSpeech.capability(context.applicationContext, silent)
            },
            stt = voiceModels.stt,
        )
    }
    val ui by vm.state.collectAsStateWithLifecycle()
    val probe by vm.speechProbe.collectAsStateWithLifecycle()
    LaunchedEffect(ui.sttCatalog != null) {
        if (ui.sttCatalog == null) vm.ensureListed()
        vm.clearSpeechProbe()
    }
    val actions = SpeechPickActions(
        pick = { vm.pickSpeech(it); onBack() },
        pickRef = { vm.pickSttModel(it) },
        pickModel = { pid, model -> vm.pickSpeechModel(pid, model, onPicked = onBack) },
        openFunAsr = { liveProbe = LiveProbeUi(); funAsrOpen = true },
        useFunAsr = {
            when (val last = settings?.lastLive) {
                is SpeechChoice.FunAsr -> { settings.saveFunAsr(last.url, last.language); vm.pickSpeech(settings.choice.value) }
                is SpeechChoice.Bailian -> { settings.saveBailian("", last); vm.pickSpeech(settings.choice.value) }
                else -> { liveProbe = LiveProbeUi(); funAsrOpen = true }
            }
        },
    )
    fun funAsrDone() {
        funAsrSaved = funAsrSaved(); funAsrLast = settings?.lastLive
        settings?.let { vm.pickSpeech(it.choice.value) }
    }
    when {
        funAsrOpen -> {
            BackHandler { funAsrOpen = false }
            FunAsrSetupPage(
                FunAsrTab.of(ui.speech.takeIf { it is SpeechChoice.FunAsr || it is SpeechChoice.Bailian } ?: funAsrLast), funAsrSaved, liveProbe,
                onTab = { if (!liveProbe.testing) liveProbe = LiveProbeUi() },
                onSaveLocal = { url, language ->
                    probeThen(FunAsrProtocol(language), url, emptyMap()) {
                        checkNotNull(settings).saveFunAsr(url, language)
                        funAsrDone(); funAsrOpen = false
                    }
                },
                onSaveBailian = { input ->
                    val usable = input.key.ifBlank { settings?.bailianKey(input.region).orEmpty() }
                    if (usable.isBlank()) liveProbe = LiveProbeUi(error = tr(VoiceR.string.speech_live_auth))
                    else probeThen(BailianProtocol(input.model, input.language), input.region.endpoint(input.workspace), mapOf("Authorization" to "Bearer $usable")) {
                        checkNotNull(settings).saveBailian(input.key, SpeechChoice.Bailian(input.model, input.region, input.workspace, input.language))
                        funAsrDone(); funAsrOpen = false
                    }
                },
                onClearBailian = { region -> settings?.clearBailian(region); funAsrDone() },
            ) { funAsrOpen = false }
        }
        ui.sttCatalog != null -> SpeechInputPage(ui, actions, onBack, onOpenVoicePacks, onAsk)
        else -> SpeechModelContent(ui, probe, actions, onBack, funAsrLast != null)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpeechModelContent(
    ui: ModelSetupUi, probe: Map<String, String>, actions: SpeechPickActions, onBack: () -> Unit,
    funAsrConfigured: Boolean = false,
) {
    val c = EzerTheme.colors
    val system = ui.systemSpeech
    val choice = ui.speech
    val systemSelected = system.usable && (choice == SpeechChoice.System || choice == SpeechChoice.Auto)
    Page(tr(R.string.role_speech), onBack) {
        PageIntro(tr(R.string.speech_hint))
        GroupCard {
            RadioRow(
                tr(VoiceR.string.speech_system), selected = systemSelected, enabled = system.available,
                onClick = { actions.pick(SpeechChoice.System) }, first = true,
                subtitle = tr(
                    when {
                        !system.available -> R.string.speech_system_none_note
                        !system.responsive -> R.string.speech_system_silent_note
                        system.onDevice -> R.string.speech_system_note
                        else -> R.string.speech_system_note_online
                    },
                ),
                trailing = {
                    when {
                        system.usable -> StatusPill(tr(R.string.speech_tag_ok), PillTone.Ok)
                        system.available -> StatusPill(tr(R.string.speech_tag_silent), PillTone.Neutral)
                        else -> StatusPill(tr(R.string.speech_tag_none), PillTone.Neutral)
                    }
                },
            )
            RadioRow(
                tr(DesignR.string.models_off), selected = choice == SpeechChoice.Off, onClick = { actions.pick(SpeechChoice.Off) },
                note = tr(R.string.speech_off_note),
            )
        }
        LiveRows(choice, funAsrConfigured, actions)
        SpeechOptions.groups(ui.providers).forEach { g ->
            val p = g.provider
            val testing = ui.speechTesting == p.id
            GroupLabel(providerLabel(p))
            val picked = (choice as? SpeechChoice.Provider)
                ?.takeIf { it.providerId == p.id }?.model
            val rows = if (picked != null && picked !in g.models) g.models + picked else g.models
            GroupCard {
                rows.forEachIndexed { i, id ->
                    RadioRow(
                        id, selected = id == picked, onClick = { actions.pickModel(p.id, id) }, first = i == 0,
                        titleStyle = ModelIdStyle, enabled = ui.speechTesting == null,
                        trailing = { CapabilityTag(tr(R.string.speech_tag_speech)) },
                    )
                }
                Box(Modifier.testTag("speech-manual-${p.name}")) {
                    ManualModel(p, if (testing) ListState.Running else null, first = rows.isEmpty()) { actions.pickModel(p.id, it) }
                }
            }
            when {
                probe[p.id] != null -> {
                    val why = probe.getValue(p.id)
                    val into = remember { BringIntoViewRequester() }
                    LaunchedEffect(why) { into.bringIntoView() }
                    FooterNote(why, Modifier.bringIntoViewRequester(into).testTag("speech-pick-failed"), color = c.bad)
                }
                testing && rows.isNotEmpty() -> FooterNote(ModelSetupCopy.TESTING, Modifier.testTag("speech-pick-running"))
            }
        }
        FooterNote(tr(R.string.speech_footer))
    }
}

@Composable
private fun LiveRows(choice: SpeechChoice, funAsr: Boolean, actions: SpeechPickActions) {
    GroupLabel(tr(R.string.speech_live_group))
    GroupCard {
        val using = when (choice) {
            is SpeechChoice.FunAsr -> funAsrTabName(FunAsrTab.Local) + " · " + FunAsrProtocol.hostOf(choice.url)
            is SpeechChoice.Bailian -> funAsrTabName(FunAsrTab.of(choice)) + " · " + choice.model
            else -> null
        }
        LiveServiceRow(
            tr(VoiceR.string.speech_funasr_service), using ?: tr(R.string.speech_funasr_choose_note),
            selected = using != null, configured = funAsr, first = true, tag = "speech-funasr-edit",
            onPick = actions.useFunAsr, onOpen = actions.openFunAsr,
        )
    }
}
