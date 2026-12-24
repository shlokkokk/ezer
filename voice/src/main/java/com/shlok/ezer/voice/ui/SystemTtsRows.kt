package com.shlok.ezer.voice.ui

import com.shlok.ezer.design.R as DesignR
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.voice.R
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.SheetTrailing
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.voice.SystemTtsDiscovery
import com.shlok.ezer.voice.SystemTtsEngineInfo
import com.shlok.ezer.voice.SystemTtsVoiceInfo
import com.shlok.ezer.voice.model.TtsSelectionController
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import java.util.Locale

internal fun chooseSystemTtsEngine(tts: TtsSelectionController, settings: VoiceSettings, engine: String): Boolean {
    val changed = try {
        tts.setSystemEngine(engine)
    } catch (e: Exception) {
        return false
    }
    if (changed) settings.setVoice("")
    return changed
}

internal fun engineLabels(engines: List<SystemTtsEngineInfo>): Map<String, String> {
    val duplicated = engines.groupBy { it.label }.filterValues { it.size > 1 }.keys
    return engines.associate { it.packageName to if (it.label in duplicated) "${it.label} (${it.packageName})" else it.label }
}

@Composable
fun SystemTtsRows(
    voiceModels: VoiceModelEnvironment,
    settings: VoiceSettings,
    onChanged: () -> Unit,
    onAudition: ((SystemTtsVoiceInfo) -> Unit)? = null,
    auditioningVoice: String? = null,
    onVoicesClosed: () -> Unit = {},
    first: Boolean = true,
) {
    val context = LocalContext.current
    val state by settings.state.collectAsStateWithLifecycle()
    val catalog by voiceModels.catalog.state.collectAsStateWithLifecycle()
    val engine = remember(catalog) { voiceModels.tts.systemEngine() }
    val engines by produceState(emptyList<SystemTtsEngineInfo>()) { value = SystemTtsDiscovery.engines(context) }
    val voices by produceState<List<SystemTtsVoiceInfo>?>(null, engine) {
        value = null
        val preferred = AppLanguage.resolved(context).speechTag?.let(Locale::forLanguageTag) ?: Locale.getDefault()
        value = SystemTtsDiscovery.voices(context, engine, preferred)
    }
    var enginesOpen by remember { mutableStateOf(false) }
    var voicesOpen by remember { mutableStateOf(false) }
    val labels = engineLabels(engines)

    ListRow(
        null, tr(R.string.voice_tts_engine), first = first, onClick = { enginesOpen = true },
        modifier = Modifier.testTag("tts-engine"),
    ) {
        RowValue(if (engine.isBlank()) tr(R.string.voice_engine_default) else labels[engine] ?: engine)
        RowChevron()
    }
    if (enginesOpen) {
        val actions = listOf(SheetAction(tr(R.string.voice_engine_default)) {
            if (chooseSystemTtsEngine(voiceModels.tts, settings, "")) onChanged()
        }) + engines.map { info ->
            SheetAction(labels[info.packageName] ?: info.label) {
                if (chooseSystemTtsEngine(voiceModels.tts, settings, info.packageName)) onChanged()
            }
        }
        ActionSheet(tr(R.string.voice_tts_engine), actions) { enginesOpen = false }
    }

    val current = voices?.firstOrNull { it.name == state.voice }
    ListRow(null, tr(R.string.voice_voice), onClick = { voicesOpen = true }, modifier = Modifier.testTag("tts-voice")) {
        RowValue(if (state.voice.isBlank()) tr(R.string.voice_voice_default) else current?.displayName ?: state.voice)
        RowChevron()
    }
    if (voicesOpen) {
        val actions = listOf(SheetAction(tr(R.string.voice_voice_default), searchable = false) {
            settings.setVoice("")
            onChanged()
        }) + voices.orEmpty().map { voice ->
            val playing = auditioningVoice == voice.name
            SheetAction(
                voice.displayName,
                trailing = onAudition?.let { play ->
                    SheetTrailing(
                        if (playing) EzerIcons.Stop else EzerIcons.Sound,
                        if (playing) tr(DesignR.string.chat_audio_stop) else tr(R.string.voice_audition, voice.displayName),
                    ) { play(voice) }
                },
            ) {
                settings.setVoice(voice.name)
                onChanged()
            }
        }
        ActionSheet(tr(R.string.voice_voice), actions, searchHint = tr(DesignR.string.search)) {
            voicesOpen = false
            onVoicesClosed()
        }
    }
}
