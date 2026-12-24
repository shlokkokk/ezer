package com.shlok.ezer.voice.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.ui.models.MediaAddProvider
import com.shlok.ezer.settings.ui.models.MediaTest
import com.shlok.ezer.settings.ui.models.MediaTryPill
import com.shlok.ezer.ui.components.ModelIdStyle
import com.shlok.ezer.settings.ui.models.ModelSetupUi
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.settings.ui.models.VendorDirectoryRequest
import com.shlok.ezer.settings.ui.models.VendorFilter
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.ondevice.VoicePackStatus
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.strings.settings

@Composable
internal fun SpeechInputPage(
    ui: ModelSetupUi, actions: SpeechPickActions, onBack: () -> Unit,
    onOpenVoicePacks: (() -> Unit)?, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val environment = remember { VoiceModelEnvironment.get(context) }
    val voiceVm = rememberVoiceCatalogViewModel(environment)
    val packsVm = remember { VoicePacksViewModel.forApp(context, scope) }
    val packCards by packsVm.cards.collectAsStateWithLifecycle()
    val resumed = rememberResumeCount()
    LaunchedEffect(resumed) { packsVm.refresh() }
    val catalog = requireNotNull(ui.sttCatalog)
    val system = ui.systemSpeech
    val selection = catalog.selections.stt
    val selectedRef = (selection as? SttSelection.Model)?.ref
    val systemSelected = system.usable &&
        (selection == SttSelection.Model(SttSelectionController.SYSTEM_STT_REF) || selection == SttSelection.Auto)
    val all = voiceOptions(VoiceCapability.STT, catalog, ui.providers)
    val systemOption = all.firstOrNull { it.source == VoiceSource.Device }
    val badge = voicePackBadge(environment, catalog, resumed)
    val packs = all.filter { it.source == VoiceSource.OnDevice && (badge(it) == null || it.ref == selectedRef) }
    val online = all.filter { it.source is VoiceSource.ChatAccount || it.source is VoiceSource.Service }
        .groupBy { (it.source as? VoiceSource.ChatAccount)?.name ?: (it.source as VoiceSource.Service).name }
    val entries = packCards.associateBy { it.entry.id }

    Page(S.voiceEngine.hubStt, onBack) {
        PageIntro(S.settings.speechHint)
        GroupCard {
            RadioRow(
                S.design.modelsOff, selected = selection == SttSelection.Off, first = true,
                onClick = { actions.pick(SpeechChoice.Off) }, subtitle = S.settings.speechOffNote,
                modifier = Modifier.testTag("speech-off"),
            )
        }
        GroupLabel(S.settings.voiceThisPhone)
        GroupCard {
            val systemNote = when {
                !system.available -> S.settings.speechSystemNoneNote
                !system.responsive -> S.settings.speechSystemSilentNote
                else -> listOf(
                    S.voiceEngine.traitLive,
                    if (system.onDevice) S.voiceEngine.speechSystemOffline else S.voiceEngine.speechSystemOnline,
                    S.voiceEngine.traitFree,
                ).joinToString(" · ")
            }
            SttRow(
                S.settings.voiceSystemStt, systemNote, systemSelected, first = true, enabled = system.available,
                option = systemOption?.takeIf { system.usable }, viewModel = voiceVm, mono = false, tag = "speech-system",
                onPick = { actions.pick(SpeechChoice.System) },
            )
            packs.forEach { option ->
                val entry = entries[option.ref.modelId]?.entry
                val note = listOf(S.voiceEngine.traitAfter, S.settings.voiceTraitOffline, S.voiceEngine.traitFree).joinToString(" · ") +
                    (entry?.let { "\n" + languagesText(it) } ?: "")
                SttRow(
                    voiceModelDisplayName(option.model), note, option.ref == selectedRef, option = option, viewModel = voiceVm,
                    badge = badge(option),
                    onPick = { actions.pickRef(voiceVm.ensureInCatalog(option)) },
                )
            }
            if (packsVm.visible && onOpenVoicePacks != null) {
                val installed = packCards.count { it.status != VoicePackStatus.NotInstalled }
                val left = packCards.size - installed
                ListRow(
                    EzerIcons.Download, S.voiceEngine.packsTitle,
                    subtitle = when {
                        installed == 0 -> S.settings.voicePacksEntrySub
                        left == 0 -> S.settings.voicePacksEntryManage
                        else -> S.settings.voicePacksEntryMore(count = left)
                    },
                    onClick = onOpenVoicePacks, modifier = Modifier.testTag("speech-voice-packs"),
                ) {
                    RowValue(if (installed == 0) S.settings.voicePackStatusNotInstalled else S.settings.voicePacksInstalled(count = installed))
                    RowChevron()
                }
            }
        }
        online.forEach { (name, options) ->
            GroupLabel(name)
            GroupCard {
                options.forEachIndexed { i, option ->
                    val note = (option.traits.mapNotNull { traitText(it) } + S.settings.voiceTraitPaid).joinToString(" · ")
                    SttRow(
                        voiceModelDisplayName(option.model), note, option.ref == selectedRef, first = i == 0,
                        option = option, viewModel = voiceVm,
                        onPick = { actions.pickRef(voiceVm.ensureInCatalog(option)) },
                    )
                }
            }
        }
        VoiceBackups(VoiceCapability.STT, catalog, ui.providers, voiceVm) { onAsk(VendorDirectoryRequest.Ask(Ability.Listen)) }
        MediaAddProvider(Ability.Listen, VendorFilter.Voice, ui.providers, noneConnected = false, onAsk = onAsk)
    }
}

@Composable
private fun traitText(trait: VoiceTrait): String? = when (trait) {
    VoiceTrait.Live -> S.voiceEngine.traitLive
    VoiceTrait.AfterSpeech -> S.voiceEngine.traitAfter
    else -> null
}

@Composable
private fun SttRow(
    title: String, subtitle: String, selected: Boolean, onPick: () -> Unit,
    option: VoiceOption?, viewModel: VoiceCatalogViewModel,
    first: Boolean = false, enabled: Boolean = true, mono: Boolean = true,
    badge: String? = null, tag: String? = null,
) {
    val c = EzerTheme.colors
    val probes by viewModel.probes.collectAsStateWithLifecycle()
    val transcripts by viewModel.transcripts.collectAsStateWithLifecycle()
    val fp = option?.takeIf { it.offer == null }?.let { viewModel.probeFingerprint(it.ref) }
    val probe = fp?.let { probes[it] } ?: VoiceProbeUi.Idle
    val heard = fp?.let { transcripts[it] }.orEmpty()
    val rowTag = tag ?: option?.let { "voice-choice-${it.ref.serviceId}-${it.ref.modelId}" } ?: "speech-row"
    RadioRow(
        title, selected = selected, onClick = onPick, subtitle = subtitle, first = first, enabled = enabled,
        titleStyle = if (mono) ModelIdStyle else com.shlok.ezer.ui.theme.EzerType.Body,
        modifier = Modifier.testTag(rowTag),
        below = if (badge == null && !(selected && probe != VoiceProbeUi.Idle)) null else {
            {
                Column {
                    badge?.let { StatusPill(it, PillTone.Warn, Modifier.padding(top = 4.dp).testTag("voice-badge-${option?.ref?.modelId}")) }
                    if (selected) when (probe) {
                        is VoiceProbeUi.Listening -> SttListeningPanel(probe) { option?.let { viewModel.finishStt(it.ref) } }
                        is VoiceProbeUi.Failed -> Text(voiceErrorText(probe.error), Modifier.padding(top = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = c.bad)
                        VoiceProbeUi.Verified -> if (heard.isNotBlank()) {
                            Text(S.settings.voiceHeard(heard = heard), Modifier.padding(top = 4.dp).testTag("speech-heard"), fontSize = 13.sp, lineHeight = 18.sp, color = c.ink2)
                        }
                        else -> Unit
                    }
                }
            }
        },
    ) {
        if (selected && option != null) {
            val test = when (probe) {
                VoiceProbeUi.Idle -> MediaTest.Idle
                VoiceProbeUi.Verified -> MediaTest.Ok
                is VoiceProbeUi.Failed -> MediaTest.Failed("")
                else -> MediaTest.Running
            }
            MediaTryPill(
                test, S.voiceEngine.tryStt, S.settings.voiceTryListening,
                onTest = { if (probe.isActive) viewModel.stopProbe(option.ref) else viewModel.tryChoice(option, "") },
                stoppable = true, tag = "speech-try",
            )
        }
    }
}

