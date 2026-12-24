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
    val batterySaver: Boolean = false,
    val hot: Boolean = false,
    /** A call, a recording, a video app or Ezer's own dictation. */
    val micInUse: Boolean = false,
    val inCall: Boolean = false,
    /** Ezer reads something aloud, which could be its own name. */
    val ezerSpeaks: Boolean = false,
)

/** Listening, or the one reason that matters most to the user. */
enum class WakeState { Listening, Off, NoMic, NotAssistant, NoPhrase, Locked, WaitsForApp, WaitsForCharger, BatterySaver, Hot, MicInUse, EzerSpeaks }

object WakeRules {
    fun state(s: WakeSituation): WakeState = when {
        s.choice == WakeWhen.Off -> WakeState.Off
        !s.micAllowed -> WakeState.NoMic
        !s.isAssistant -> WakeState.NotAssistant
        !s.phraseUsable -> WakeState.NoPhrase
        s.micInUse || s.inCall -> WakeState.MicInUse
        s.ezerSpeaks -> WakeState.EzerSpeaks
        s.locked -> WakeState.Locked
        s.choice == WakeWhen.AppOpen && !s.appOpen -> WakeState.WaitsForApp
        s.choice == WakeWhen.Charging && !s.charging -> WakeState.WaitsForCharger
        s.hot -> WakeState.Hot
        s.batterySaver && !s.charging -> WakeState.BatterySaver
        else -> WakeState.Listening
    }

    /** Off, or nothing the phone does by itself can change it: then no service has to wait. */
    fun gone(state: WakeState): Boolean = state in setOf(WakeState.Off, WakeState.NoMic, WakeState.NotAssistant, WakeState.NoPhrase)
}

/**
 * Lets only sound through that stands out from the room. In a quiet room the model does not run, which is most of the
 * battery. [before] chunks are kept, so the first sound of the phrase is not cut off.
 */
class SoundGate(private val before: Int = 5, private val after: Int = 12) {
    private val kept = ArrayDeque<ShortArray>()
    private var floor = START_FLOOR
    private var open = 0

    /** What the model should hear now, oldest first. */
    fun pass(chunk: ShortArray): List<ShortArray> {
        val loud = level(chunk)
        val speech = loud > maxOf(floor * ABOVE, QUIETEST)
        // Rises slowly and falls fast, so talking does not become the new silence.
        floor += (loud - floor) * if (loud < floor) FALL else RISE
        if (speech) open = after else if (open > 0) open--
        if (open == 0) {
            kept.addLast(chunk.copyOf())
            if (kept.size > before) kept.removeFirst()
            return emptyList()
        }
        return (kept.toList() + listOf(chunk)).also { kept.clear() }
    }

    private fun level(chunk: ShortArray): Double =
        if (chunk.isEmpty()) 0.0 else kotlin.math.sqrt(chunk.sumOf { it.toDouble() * it } / chunk.size)

    private companion object {
        const val START_FLOOR = 100.0
        const val QUIETEST = 45.0
        const val ABOVE = 1.8
        const val RISE = 0.01
        const val FALL = 0.2
    }
}
