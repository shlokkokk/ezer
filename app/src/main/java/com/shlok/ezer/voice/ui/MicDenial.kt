package com.shlok.ezer.voice.ui

import android.Manifest
import com.shlok.ezer.ui.components.PermissionDenial

internal object MicDenial {
    val InputBar = PermissionDenial("voice_input", "mic_denied", Manifest.permission.RECORD_AUDIO)
    val Call = PermissionDenial("voice_call", "mic_denied", Manifest.permission.RECORD_AUDIO)
}
