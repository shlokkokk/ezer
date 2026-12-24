package com.shlok.ezer.voice.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.BackupItem
import com.shlok.ezer.ui.components.BackupList
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceFallbacks

/**
 * What takes over when the chosen voice model fails. Nothing is shown while no model is chosen, or one that cannot hand
 * over: the phone's own recognition and models that write while the user speaks keep no recording to pass on.
 */
@Composable
fun VoiceBackups(
    capability: VoiceCapability,
    snapshot: VoiceCatalogSnapshot,
    providers: List<Provider>,
    voiceVm: VoiceCatalogViewModel,
    onAddAccount: () -> Unit,
) {
    val selections = snapshot.selections
    val (primary, chain) = when (capability) {
        VoiceCapability.STT -> (selections.stt as? SttSelection.Model)?.ref to selections.sttFallbacks
        VoiceCapability.TTS -> selections.tts to selections.ttsFallbacks
        VoiceCapability.REALTIME -> selections.realtime to selections.realtimeFallbacks
    }
    if (primary == null || snapshot.modelOf(primary)?.let { VoiceFallbacks.eligible(it, capability) } != true) return
    val options = voiceOptions(capability, snapshot, providers)
    var picking by rememberSaveable(capability.name) { mutableStateOf<Int?>(null) }

    BackupList(
        chain.map { ref ->
            val option = options.firstOrNull { it.ref == ref }
            BackupItem(
                "${ref.serviceId}/${ref.modelId}", option?.let { voiceModelDisplayName(it.model) } ?: ref.modelId,
                option?.let { voiceSourceLabel(it.source) }.orEmpty(), missing = option == null,
            )
        },
        VoiceFallbacks.MAX, "voice-backup",
        onPick = { picking = it },
        onRemove = { voiceVm.catalog.setFallback(capability, it, null) },
        onMove = { from, to -> voiceVm.catalog.moveFallback(capability, from, to) },
        note = when (capability) {
            VoiceCapability.STT -> S.voiceEngine.backupsNoteStt
            VoiceCapability.TTS -> S.voiceEngine.backupsNoteTts
            VoiceCapability.REALTIME -> null
        },
    )

    val slot = picking ?: return
    val candidates = options.filter { it.ref != primary && VoiceFallbacks.eligible(it.model, capability) }
    ActionSheet(
        title = S.voiceEngine.backupsPick,
        actions = candidates.map { option ->
            SheetAction(S.voiceEngine.backupsOption(voice = voiceModelDisplayName(option.model), source = voiceSourceLabel(option.source))) {
                picking = null
                voiceVm.catalog.setFallback(capability, slot, voiceVm.ensureInCatalog(option))
            }
        } + SheetAction(S.voiceEngine.backupsAddAccount, EzerIcons.Plus, searchable = false) { picking = null; onAddAccount() },
        searchHint = S.design.search,
        onDismiss = { picking = null },
    )
}
