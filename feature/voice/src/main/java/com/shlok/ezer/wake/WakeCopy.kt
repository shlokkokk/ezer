package com.shlok.ezer.wake

import com.shlok.ezer.core.voice.WakePhrase
import com.shlok.ezer.core.voice.WakeState
import com.shlok.ezer.core.voice.WakeWhen
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voice

internal object WakeCopy {
    fun state(state: WakeState): String = when (state) {
        WakeState.Listening -> S.voice.wakeListening
        WakeState.Off -> S.voice.wakeOff
        WakeState.NoMic -> S.voice.wakeNoMic
        WakeState.NotAssistant -> S.voice.wakeNotAssistant
        WakeState.NoPhrase -> S.voice.wakeNoPhrase
        WakeState.Locked -> S.voice.wakeLocked
        WakeState.WaitsForApp -> S.voice.wakeWaitsApp
        WakeState.WaitsForCharger -> S.voice.wakeWaitsCharger
        WakeState.BatterySaver -> S.voice.wakeSaver
        WakeState.Hot -> S.voice.wakeHot
        WakeState.MicInUse -> S.voice.wakeMicUsed
        WakeState.EzerSpeaks -> S.voice.wakeSpeaks
        WakeState.Silenced -> S.voice.wakeSilenced
    }

    fun choice(choice: WakeWhen): String = when (choice) {
        WakeWhen.Off -> S.voice.wakeOff
        WakeWhen.AppOpen -> S.voice.wakeWhenOpen
        WakeWhen.Charging -> S.voice.wakeWhenCharging
        WakeWhen.Always -> S.voice.wakeWhenAlways
    }

    /** Null when there is nothing to say. */
    fun quality(quality: WakePhrase.Quality): String? = when (quality) {
        WakePhrase.Quality.Good -> null
        WakePhrase.Quality.Short -> S.voice.wakeShort
        WakePhrase.Quality.Empty -> S.voice.wakeEmpty
        WakePhrase.Quality.Long -> S.voice.wakeLong
        WakePhrase.Quality.Letters -> S.voice.wakeLetters
    }
}
