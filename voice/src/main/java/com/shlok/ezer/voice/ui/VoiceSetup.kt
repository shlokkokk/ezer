package com.shlok.ezer.voice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.CapabilityTag
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.SheetTrailing
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.TagTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.VoicePlayer
import com.shlok.ezer.voice.model.ProviderVoiceOffers
import com.shlok.ezer.voice.model.adapters.SttHooks
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.voice.model.VoiceAccountManager
import com.shlok.ezer.voice.model.CallEngine
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceModel
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.model.VoiceModelProbe
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.model.VoiceSelections
import com.shlok.ezer.voice.model.VoiceVoices
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.ui.components.ModelIdStyle
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine

/** Catalog state, probes and account actions shared by the voice pages; one per page, players stop with it. */
@Composable
fun rememberVoiceCatalogViewModel(voiceModels: VoiceModelEnvironment): VoiceCatalogViewModel {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { VoicePlayer(context) }
    val viewModel = remember(voiceModels) {
        val manager = VoiceAccountManager(voiceModels.catalog, requireNotNull(voiceModels.credentialStore))
        val probe = VoiceModelProbe(
            environment = voiceModels,
            startStt = { ref -> voiceModels.stt.start(context, ref, null, SttHooks()) },
            synthesize = { ref, request ->
                voiceModels.tts.createTts(context, ref, TtsCapabilities()).synthesize(request)
            },
            connectRealtime = { ref ->
                val controller = voiceModels.realtime
                controller.provider(ref).connect(controller.profile(ref), controller.credentials(ref), "", false).close()
            },
        )
        VoiceCatalogViewModel(
            environment = voiceModels,
            manager = manager,
            probe = probe,
            scope = scope,
            playAudio = { bytes, mime -> player.play(bytes, mime) },
            playAudioWithStatus = { bytes, mime, onStarted -> player.playAndAwait(bytes, mime, onStarted) },
            onStopAudio = { player.stop() },
        )
    }
    DisposableEffect(viewModel) { onDispose { viewModel.stopAllProbes() } }
    return viewModel
}

fun selectReadAloud(voiceModels: VoiceModelEnvironment, settings: VoiceSettings, ref: VoiceModelRef) {
    val switching = voiceModels.tts.migrated && voiceModels.tts.current() != ref
    voiceModels.tts.select(ref)
    if (switching) settings.setVoice("")
}

/** Writes a chat-account offer into the catalog the first time it is picked or tested. */
fun VoiceCatalogViewModel.ensureInCatalog(choice: VoiceOption): VoiceModelRef {
    val provider = choice.provider ?: return choice.ref
    val offer = choice.offer ?: return choice.ref
    return ProviderVoiceOffers.adopt(catalog, provider, offer, choice.ref.capability)
}

/** Runs the capability's own test: a real sentence for speech input, a played sample for reading, a connection for calls. */
fun VoiceCatalogViewModel.tryChoice(choice: VoiceOption, sample: String, ttsRequest: TtsRequest = TtsRequest(sample)) {
    val ref = ensureInCatalog(choice)
    when (ref.capability) {
        VoiceCapability.STT -> verifyStt(ref)
        VoiceCapability.TTS -> verifyTts(ref, ttsRequest)
        VoiceCapability.REALTIME -> verifyRealtime(ref)
    }
}

@Composable
fun voiceSourceLabel(source: VoiceSource): String = when (source) {
    VoiceSource.Device -> S.voiceEngine.sourceDevice
    VoiceSource.OnDevice -> S.voiceEngine.engineOnDevice
    is VoiceSource.ChatAccount -> S.voiceEngine.sourceAccount(account = source.name)
    is VoiceSource.Service -> S.voiceEngine.sourceService(service = source.name)
}

@Composable
private fun voiceTraitLabel(trait: VoiceTrait): String = (when (trait) {
        VoiceTrait.Live -> S.voiceEngine.traitLive
        VoiceTrait.AfterSpeech -> S.voiceEngine.traitAfter
        VoiceTrait.Free -> S.voiceEngine.traitFree
        VoiceTrait.StreamingRead -> S.voiceEngine.traitStreamingRead
        VoiceTrait.WholeRead -> S.voiceEngine.traitWholeRead
        VoiceTrait.Interruptible -> S.voiceEngine.traitInterruptible
        VoiceTrait.PhoneOnly -> S.voiceEngine.traitPhoneOnly
    })

/**
 * The options card every use page shares: name, where it comes from, what it is like, and a test right beside it.
 * Picking never leaves the page, so the user can test what they just chose.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceOptionList(
    choices: List<VoiceOption>,
    selected: VoiceModelRef?,
    testLabel: String,
    viewModel: VoiceCatalogViewModel,
    onPick: (VoiceOption) -> Unit,
    onTest: (VoiceOption) -> Unit,
    pickable: (VoiceOption) -> Boolean = { true },
    extraTop: (@Composable () -> Unit)? = null,
    
    badge: (VoiceOption) -> String? = { null },
) {
    val probes by viewModel.probes.collectAsStateWithLifecycle()
    val transcripts by viewModel.transcripts.collectAsStateWithLifecycle()
    val c = EzerTheme.colors
    GroupCard {
        extraTop?.invoke()
        choices.forEachIndexed { index, choice ->
            val fp = if (choice.offer == null) viewModel.probeFingerprint(choice.ref) else null
            val probe = fp?.let { probes[it] } ?: VoiceProbeUi.Idle
            val transcript = fp?.let { transcripts[it] }.orEmpty()
            RadioRow(
                voiceModelDisplayName(choice.model),
                selected = choice.ref == selected,
                enabled = pickable(choice),
                onClick = { onPick(choice) },
                subtitle = voiceSourceLabel(choice.source),
                first = index == 0 && extraTop == null,
                titleStyle = ModelIdStyle,
                modifier = Modifier.testTag("voice-choice-${choice.ref.serviceId}-${choice.ref.modelId}"),
                below = {
                    Column {
                        val note = badge(choice)
                        if (choice.traits.isNotEmpty() || note != null) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                note?.let { StatusPill(it, PillTone.Warn, Modifier.testTag("voice-badge-${choice.ref.serviceId}-${choice.ref.modelId}")) }
                                choice.traits.forEach { trait ->
                                    CapabilityTag(voiceTraitLabel(trait), if (trait == VoiceTrait.Live || trait == VoiceTrait.StreamingRead || trait == VoiceTrait.Interruptible) TagTone.Accent else TagTone.Neutral)
                                }
                            }
                        }
                        when (probe) {
                            VoiceProbeUi.Idle -> if (choice.verified) Text(S.voiceEngine.catalogVerified, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = c.ok)
                            VoiceProbeUi.Running -> Text(S.voiceEngine.catalogTesting, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = c.ink3)
                            is VoiceProbeUi.Listening -> SttListeningPanel(probe) { viewModel.finishStt(choice.ref) }
                            VoiceProbeUi.Playing -> Text(S.voiceEngine.playing, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = c.ink2)
                            is VoiceProbeUi.Failed -> Text(voiceErrorText(probe.error), Modifier.padding(top = 4.dp), style = EzerType.Hint, color = c.bad)
                            VoiceProbeUi.Verified -> {
                                val label = if (transcript.isNotBlank()) "${S.voiceEngine.catalogVerified} · “$transcript”"
                                else S.voiceEngine.catalogVerified
                                Text(label, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = c.ok)
                            }
                        }
                    }
                },
                trailing = {
                    EzerButton(
                        if (probe.isActive) S.design.chatAudioStop else testLabel,
                        onClick = { if (probe.isActive) viewModel.stopProbe(choice.ref) else onTest(choice) },
                        kind = if (probe.isActive) ButtonKind.Secondary else ButtonKind.Tonal,
                        size = ButtonSize.Small,
                        modifier = Modifier.testTag("voice-try-${choice.ref.serviceId}-${choice.ref.modelId}"),
                    )
                },
            )
        }
    }
}

@Composable
fun SttListeningPanel(probe: VoiceProbeUi.Listening, onFinish: () -> Unit) {
    val c = EzerTheme.colors
    if (probe.converting) {
        Text(S.voiceEngine.catalogTesting, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = c.ink3)
        return
    }
    Row(
        Modifier
            .padding(top = 6.dp)
            .background(c.fill, EzerShapes.Button)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            VoiceWave(probe.level, flat = false, reduceMotion = EzerTheme.reduceMotion, color = c.accent)
            Text(probe.transcript.ifBlank { S.voiceEngine.catalogListening }, style = EzerType.Hint, color = c.ink2)
        }
        if (probe.canFinish) {
            EzerButton(S.voiceEngine.resultDone, onClick = onFinish, kind = ButtonKind.Primary, size = ButtonSize.Small)
        }
    }
}

/**
 * A list of voices in a bottom sheet; the saved one is listed even when it is not a known voice. The last row takes
 * any voice id (a cloned voice, one newer than the list), so the list never limits what can be used. The first row goes
 * back to the service's default voice. With [onAudition] each voice gets a listen button; the caller owns playback and
 * stops it when the sheet goes away.
 */
@Composable
fun VoicePickerSheet(
    voices: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    model: VoiceModel? = null,
    onAudition: ((String) -> Unit)? = null,
    auditioningVoice: String? = null,
) {
    var typing by remember { mutableStateOf(false) }
    if (typing) {
        TextEntryDialog(
            title = S.voiceEngine.enterVoiceId, label = S.voiceEngine.voiceId,
            onDismiss = onDismiss, onConfirm = { onPick(it); onDismiss() }, tag = "voice-id-input",
        )
        return
    }
    val actions = listOf(SheetAction(S.voiceEngine.voiceDefault, searchable = false) { onPick("") }) +
        voices.filter { it.isNotBlank() }.map { voice ->
            val label = VoiceVoices.label(model, voice)
            val playing = auditioningVoice == voice
            SheetAction(
                label,
                trailing = onAudition?.let { play ->
                    SheetTrailing(
                        if (playing) EzerIcons.Stop else EzerIcons.Sound,
                        if (playing) S.design.chatAudioStop else S.voiceEngine.audition(voice = label),
                    ) { play(voice) }
                },
            ) {
                onPick(voice)
            }
        } +
        SheetAction(S.voiceEngine.enterVoiceId, EzerIcons.Edit, searchable = false) { typing = true }
    ActionSheet(S.voiceEngine.voice, actions, searchHint = S.design.search) { if (!typing) onDismiss() }
}

@Composable
fun voiceErrorText(error: VoiceModelError): String = when (error) {
    is VoiceModelError.PackMissing -> S.voiceEngine.packNeedsDownload
    is VoiceModelError.OnDeviceFailed -> onDeviceFailureText(error)
    is VoiceModelError.NoSpeechDetected -> S.voiceEngine.catalogNoSpeech
    else -> error.detail
}

/** Shown under each use page: where to connect more services. */
@Composable
fun VoiceMoreServices(onOpenServices: () -> Unit) {
    GroupLabel(S.voiceEngine.moreLabel)
    GroupCard {
        ListRow(EzerIcons.Plus, S.voiceEngine.moreServices, first = true, onClick = onOpenServices) { RowChevron() }
    }
}

/** The model a reference points to, or null when it no longer resolves. */
fun VoiceCatalogSnapshot.modelOf(ref: VoiceModelRef?): VoiceModel? =
    ref?.let { r -> models.firstOrNull { it.serviceId == r.serviceId && it.id == r.modelId } }

/** The display name of a selected model, or null when the reference no longer resolves. */
@Composable
fun VoiceCatalogSnapshot.nameOf(ref: VoiceModelRef?): String? = modelOf(ref)?.let { voiceModelDisplayName(it) }

@Composable
fun VoiceHubSection(
    snapshot: VoiceCatalogSnapshot,
    providers: List<Provider>,
    readAloudOn: Boolean,
    onStt: () -> Unit,
    onTts: () -> Unit,
    onCallMode: () -> Unit,
) {
    val selections = snapshot.selections
    val sttLine = when (val stt = selections.stt) {
        SttSelection.Off -> S.voiceEngine.hubOff
        SttSelection.Auto -> S.voiceEngine.sourceDevice
        is SttSelection.Model -> snapshot.nameOf(stt.ref) ?: S.voiceEngine.hubNone
    }
    val ttsName = snapshot.nameOf(selections.tts)
    val realtimeName = snapshot.nameOf(selections.realtime)
    GroupLabel(S.voiceEngine.hubGroup)
    GroupCard(Modifier.testTag("voice-hub"), note = S.voiceEngine.hubFooter) {
        ListRow(EzerIcons.Mic, S.voiceEngine.hubStt, sttLine, first = true, onClick = onStt,
            modifier = Modifier.testTag("voice-hub-stt")) { RowChevron() }
        ListRow(EzerIcons.Sound, S.voiceEngine.hubTts,
            if (readAloudOn) ttsName ?: S.voiceEngine.hubNone else S.voiceEngine.hubOff,
            onClick = onTts, modifier = Modifier.testTag("voice-hub-tts")) { RowChevron() }
        val engine = selections.resolvedEngine
        val needsSetup = when (engine) {
            CallEngine.Standard -> selections.listenUnusableForCalls() || selections.tts == null
            CallEngine.Realtime -> realtimeName == null
        }
        ListRow(EzerIcons.Handset, S.voiceEngine.hubCallMode, callModeLine(snapshot, engine),
            onClick = onCallMode, modifier = Modifier.testTag("voice-hub-call-mode")) {
            if (needsSetup) StatusPill(S.voiceEngine.hubSetup, PillTone.Warn)
            RowChevron()
        }
    }
}

/**
 * True when a call could not hear with this listen choice: device recognition only hears the microphone, and
 * offline voice packs are too slow for a call (calls use cloud speech-to-text only).
 */
fun VoiceSelections.listenUnusableForCalls(): Boolean = when (val s = stt) {
    is SttSelection.Model -> !s.ref.usableForCalls()
    else -> true
}

/** A listen model a call can use: not the phone's own recognition, and an offline voice pack only when [com.shlok.ezer.voice.ondevice.OnDeviceCatalog.callCapable]. */
fun VoiceModelRef.usableForCalls(): Boolean =
    this != com.shlok.ezer.voice.model.SttSelectionController.SYSTEM_STT_REF &&
        (!com.shlok.ezer.voice.ondevice.OnDeviceCatalog.isOnDevice(this) ||
            com.shlok.ezer.voice.ondevice.OnDeviceCatalog.callCapable(this))

/** One line for the hub row and the phone page: which engine calls use. */
@Composable
fun callModeLine(snapshot: VoiceCatalogSnapshot, engine: CallEngine): String = when (engine) {
    CallEngine.Standard -> S.voiceEngine.callModeStandardLine
    CallEngine.Realtime -> S.voiceEngine.callModeRealtimeLine(model = snapshot.nameOf(snapshot.selections.realtime) ?: S.voiceEngine.hubNone)
}

@Composable
fun RealtimeVoiceScreen(store: ProviderStore, onBack: () -> Unit, onOpenCalls: () -> Unit, onOpenServices: () -> Unit) {
    val context = LocalContext.current
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    val viewModel = rememberVoiceCatalogViewModel(voiceModels)
    val snapshot by voiceModels.catalog.state.collectAsStateWithLifecycle()
    val providers by store.providers.collectAsStateWithLifecycle()
    val choices = voiceOptions(VoiceCapability.REALTIME, snapshot, providers)
    val selected = snapshot.selections.realtime
    val selectedModel = snapshot.modelOf(selected)
    var voicesOpen by rememberSaveable { mutableStateOf(false) }
    val c = EzerTheme.colors
    Page(S.voiceEngine.hubRealtime, onBack) {
        PageIntro(S.voiceEngine.realtimeLead)
        if (selected == null) {
            GroupCard {
                ListRow(null, S.voiceEngine.realtimeEmpty, subtitle = S.voiceEngine.realtimeEmptyNote, first = true)
            }
        }
        if (choices.isEmpty()) {
            FooterNote(S.voiceEngine.realtimeNoneAvailable, Modifier.padding(top = 8.dp))
        } else {
            GroupLabel(S.voiceEngine.choicesLabel)
            VoiceOptionList(
                choices, selected, S.voiceEngine.tryRealtime, viewModel,
                onPick = { choice -> voiceModels.realtime.select(viewModel.ensureInCatalog(choice)) },
                onTest = { choice -> viewModel.tryChoice(choice, "") },
                pickable = { VoiceTrait.PhoneOnly !in it.traits },
            )
        }
        val binding = selectedModel?.realtime
        if (selectedModel != null && binding != null) {
            GroupLabel(S.voiceEngine.settingsOf(model = voiceModelDisplayName(selectedModel)))
            GroupCard {
                val speaker = binding.speaker
                ListRow(null, S.voiceEngine.voice, first = true, onClick = { voicesOpen = true },
                    modifier = Modifier.testTag("realtime-voice")) {
                    RowValue(if (speaker.isBlank()) S.voiceEngine.voiceDefault else VoiceVoices.label(speaker))
                    RowChevron()
                }
            }
            if (voicesOpen) {
                VoicePickerSheet(
                    VoiceVoices.withCurrent(VoiceVoices.realtime(binding.protocol), binding.speaker),
                    onPick = { voice -> voiceModels.catalog.upsertModel(selectedModel.copy(realtime = binding.copy(speaker = voice))) },
                    onDismiss = { voicesOpen = false },
                )
            }
        }
        GroupLabel(S.voiceEngine.realtimeAlsoUsed)
        GroupCard {
            val own = snapshot.selections.callRealtime
            ListRow(
                EzerIcons.Phone, S.voiceEngine.callsTitle,
                if (own == null) S.voiceEngine.realtimeCallsFollow
                else S.voiceEngine.realtimeCallsOwn(model = snapshot.nameOf(own) ?: own.modelId),
                first = true, onClick = onOpenCalls,
            ) { RowChevron() }
        }
        VoiceMoreServices(onOpenServices)
        FooterNote(S.voiceEngine.realtimeFooter)
    }
}
