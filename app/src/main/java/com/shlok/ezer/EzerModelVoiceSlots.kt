package com.shlok.ezer

import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.settings.ui.models.ModelVoiceSlots
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.ui.VoiceFallbackSection
import com.shlok.ezer.voice.ui.VoiceHubSection
import com.shlok.ezer.voice.ui.rememberVoiceCatalogViewModel

internal val ezerModelVoiceSlots = ModelVoiceSlots(
    hub = { catalog, providers, readAloudOn, onStt, onTts, onCallMode ->
        VoiceHubSection(catalog, providers, readAloudOn, onStt = onStt, onTts = onTts, onCallMode = onCallMode)
    },
    fallbacks = { catalog, providers ->
        val context = LocalContext.current
        val voiceVm = rememberVoiceCatalogViewModel(remember { VoiceModelEnvironment.get(context) })
        VoiceFallbackSection(VoiceCapability.STT, catalog, providers, voiceVm)
        VoiceFallbackSection(VoiceCapability.TTS, catalog, providers, voiceVm)
    },
)
