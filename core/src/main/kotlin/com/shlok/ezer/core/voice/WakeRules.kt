package com.shlok.ezer.core.voice

/** When Ezer may listen for its name. Saved by name. */
enum class WakeWhen { Off, AppOpen, Charging, Always }

/** Everything that decides about listening at one moment. */
data class WakeSituation(
    val choice: WakeWhen,
    val micAllowed: Boolean,
    val isAssistant: Boolean,
    val phraseUsable: Boolean,
    val appOpen: Boolean = false,
    val charging: Boolean = false,
    val locked: Boolean = false,
    /** The owner wants it to listen on the lock screen too. */
    val whileLocked: Boolean = false,
    val batterySaver: Boolean = false,
    val hot: Boolean = false,
    /** A call, a recording, a video app or Ezer's own dictation. */
    val micInUse: Boolean = false,
    val inCall: Boolean = false,
    /** Ezer reads something aloud, which could be its own name. */
    val ezerSpeaks: Boolean = false,
    /** The microphone is on, but the system hands over nothing at all. */
    val silenced: Boolean = false,
)

/** Listening, or the one reason that matters most to the user. */
enum class WakeState { Listening, Off, NoMic, NotAssistant, NoPhrase, Locked, WaitsForApp, WaitsForCharger, BatterySaver, Hot, MicInUse, EzerSpeaks, Silenced }

object WakeRules {
    fun state(s: WakeSituation): WakeState = when {
        s.choice == WakeWhen.Off -> WakeState.Off
        !s.micAllowed -> WakeState.NoMic
        !s.isAssistant -> WakeState.NotAssistant
        !s.phraseUsable -> WakeState.NoPhrase
        s.micInUse || s.inCall -> WakeState.MicInUse
        s.ezerSpeaks -> WakeState.EzerSpeaks
        s.locked && !s.whileLocked -> WakeState.Locked
        s.choice == WakeWhen.AppOpen && !s.appOpen -> WakeState.WaitsForApp
        s.choice == WakeWhen.Charging && !s.charging -> WakeState.WaitsForCharger
        s.hot -> WakeState.Hot
        // Always means always. A hot phone still rests, because that is about the phone and not about the battery.
        s.batterySaver && !s.charging && s.choice != WakeWhen.Always -> WakeState.BatterySaver
        s.silenced -> WakeState.Silenced
        else -> WakeState.Listening
    }

    /** Off, or nothing the phone does by itself can change it: then no service has to wait. */
    fun gone(state: WakeState): Boolean = state in setOf(WakeState.Off, WakeState.NoMic, WakeState.NotAssistant, WakeState.NoPhrase)
}
