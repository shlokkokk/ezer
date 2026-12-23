package com.shlok.ezer.settings.ui.models

import androidx.compose.runtime.Composable
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot

/**
 * Voice sections shown inside the model pages. The app shell fills them, so the model pages do not know the voice screens.
 * There is no default: a missing section would hide voice settings without anyone noticing.
 */
class ModelVoiceSlots(
    val hub: @Composable (
        catalog: VoiceCatalogSnapshot, providers: List<Provider>, readAloudOn: Boolean,
        onStt: () -> Unit, onTts: () -> Unit, onCallMode: () -> Unit,
    ) -> Unit,
    val fallbacks: @Composable (catalog: VoiceCatalogSnapshot, providers: List<Provider>) -> Unit,
)
