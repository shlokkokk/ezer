package com.shlok.ezer.voice.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.TtsProtocol
import com.shlok.ezer.settings.VoiceChoice
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.settings.normalizeVoiceSpeed
import com.shlok.ezer.settings.ttsModel
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.voice.VoicePlayback
import com.shlok.ezer.voice.VoicePlayer
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.settings.ui.models.VendorDirectoryRequest
import com.shlok.ezer.voice.streamable
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.strings.settings

@Composable
fun VoiceModelScreen(store: ProviderStore, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit = {}) {
    val context = LocalContext.current
    val settings = VoiceSettings.get(context)
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    if (voiceModels.tts.migrated) {
        ReadAloudPage(voiceModels, settings, store, onBack, onAsk)
    } else {
        VoiceModelContent(store, settings, onBack = onBack)
    }
}

@Composable
internal fun VoiceModelContent(store: ProviderStore, settings: VoiceSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by settings.state.collectAsStateWithLifecycle()
    val providers by store.providers.collectAsStateWithLifecycle()
    val choice = state.choice
    val player = remember { VoicePlayer(context) }
    val playback by player.state.collectAsStateWithLifecycle()
    var test by remember { mutableStateOf<String?>(null) }
    DisposableEffect(player, choice?.providerId, choice?.model) { onDispose { player.stop() } }

    fun saveChoice(next: VoiceChoice) {
        settings.setChoice(next)
        test = null
    }

    val previewScope = key(choice?.providerId, choice?.model) { rememberCoroutineScope() }
    Page(S.settings.roleVoice, onBack) {
        GroupCard {
            ListRow(
                null, S.settings.voiceEnable, note = S.settings.voiceEnableNote, first = true,
                trailing = { EzerSwitch(state.enabled, settings::setEnabled) },
            )
        }

        if (providers.isEmpty()) {
            FooterNote(S.settings.voiceNoProviders)
        }

        choice?.let {
            GroupCard {
                InputRow(
                    S.settings.voiceName, choice.voice, onChange = { saveChoice(choice.copy(voice = it)) },
                    placeholder = "alloy / Kore", first = true,
                )
                NumericSettingRow(
                    label = S.settings.voiceSpeed,
                    value = choice.speed.toString(),
                    placeholder = "1.0",
                    keyboard = KeyboardType.Decimal,
                    parseValid = { it.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f } != null },
                    onSave = { raw ->
                        raw.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f }?.let { v ->
                            saveChoice(choice.copy(speed = normalizeVoiceSpeed(v)))
                        }
                    },
                )
            }
            GroupLabel(S.settings.voiceProtocol)
            GroupCard {
                RadioRow(
                    S.settings.voiceProtocolOpenai, choice.protocol == TtsProtocol.OpenAiSpeech, first = true,
                    onClick = { saveChoice(choice.copy(protocol = TtsProtocol.OpenAiSpeech)) },
                )
                RadioRow(
                    S.settings.voiceProtocolGemini, choice.protocol == TtsProtocol.GeminiTts,
                    onClick = { saveChoice(choice.copy(protocol = TtsProtocol.GeminiTts)) },
                )
            }
        }

        GroupCard {
            ListRow(
                null, S.settings.voiceAutoRead, first = true,
                trailing = { EzerSwitch(state.autoRead, settings::setAutoRead) },
            )
            ListRow(
                null, S.settings.voiceSpeakTool,
                trailing = { EzerSwitch(state.speakTool, settings::setSpeakTool) },
            )
        }

        val isPlaying = playback is VoicePlayback.Loading || playback is VoicePlayback.Playing
        EzerButton(
            if (isPlaying) S.design.chatAudioStop else S.settings.voiceTest,
            onClick = {
                if (isPlaying) {
                    player.stop()
                    test = null
                    return@EzerButton
                }
                val choice = choice ?: return@EzerButton
                val caps = settings.capabilities() ?: return@EzerButton
                val tts = store.ttsModel(choice, caps) ?: return@EzerButton
                previewScope.launch {
                    test = S.settings.voiceTesting
                    try {
                        player.play(
                            tts,
                            TtsRequest(
                                voiceSample(),
                                choice.voice.ifBlank { null },
                                choice.speed,
                                "wav",
                            ),
                            streaming = streamable(choice.speed),
                        ) { test = S.settings.voiceTestOk }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        test = S.settings.voiceTestFailed(reason = e.message ?: e.javaClass.simpleName)
                    }
                }
            },
            kind = if (isPlaying) com.shlok.ezer.ui.components.ButtonKind.Secondary else com.shlok.ezer.ui.components.ButtonKind.Primary,
            enabled = choice != null || isPlaying,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        )
        playback.let { p ->
            val line = when (p) {
                VoicePlayback.Playing -> S.voiceEngine.playing
                VoicePlayback.Loading -> S.settings.voiceLoading
                is VoicePlayback.Error -> S.settings.voicePlayFailed(message = p.message)
                VoicePlayback.Idle -> null
            }
            line?.let { FooterNote(it, Modifier.padding(top = 8.dp)) }
        }
        test?.let { FooterNote(it, Modifier.padding(top = 8.dp)) }
        FooterNote(S.settings.voiceFooter, Modifier.padding(top = 10.dp))
    }
}

@Composable
internal fun NumericSettingRow(
    label: String,
    value: String,
    placeholder: String,
    keyboard: KeyboardType,
    first: Boolean = false,
    parseValid: (String) -> Boolean,
    onSave: (String) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    ListRow(null, label, first = first, onClick = { editing = true }) {
        RowValue(value)
        RowChevron()
    }
    if (editing) {
        var draft by remember(value) { mutableStateOf(value) }
        EzerDialog(
            onDismissRequest = { editing = false },
            title = { Text(label) },
            text = {
                EzerTextField(
                    draft,
                    { draft = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(placeholder) },
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSave(draft)
                        editing = false
                    },
                    enabled = parseValid(draft),
                ) {
                    Text(S.voiceEngine.resultDone)
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) {
                    Text(S.design.cancel)
                }
            },
        )
    }
}
