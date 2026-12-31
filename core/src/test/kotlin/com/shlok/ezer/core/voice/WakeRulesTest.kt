package com.shlok.ezer.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class WakeRulesTest {
    private val fine = WakeSituation(WakeWhen.Always, micAllowed = true, isAssistant = true, phraseUsable = true)

    @Test fun itListensOnlyWhenNothingSpeaksAgainstIt() {
        val cases = listOf(
            fine to WakeState.Listening,
            WakeSituation(WakeWhen.Off, false, false, false) to WakeState.Off,
            fine.copy(micAllowed = false) to WakeState.NoMic,
            fine.copy(isAssistant = false) to WakeState.NotAssistant,
            fine.copy(phraseUsable = false) to WakeState.NoPhrase,
            fine.copy(micInUse = true) to WakeState.MicInUse,
            fine.copy(inCall = true) to WakeState.MicInUse,
            fine.copy(ezerSpeaks = true) to WakeState.EzerSpeaks,
            fine.copy(locked = true) to WakeState.Locked,
            fine.copy(locked = true, whileLocked = true) to WakeState.Listening,
            fine.copy(locked = true, whileLocked = true, inCall = true) to WakeState.MicInUse,
            fine.copy(locked = true, whileLocked = true, choice = WakeWhen.AppOpen) to WakeState.WaitsForApp,
            fine.copy(hot = true, charging = true) to WakeState.Hot,
            fine.copy(batterySaver = true) to WakeState.Listening,
            fine.copy(batterySaver = true, hot = true) to WakeState.Hot,
            fine.copy(batterySaver = true, choice = WakeWhen.AppOpen, appOpen = true) to WakeState.BatterySaver,
            fine.copy(batterySaver = true, choice = WakeWhen.AppOpen, appOpen = true, charging = true) to WakeState.Listening,
            fine.copy(batterySaver = true, choice = WakeWhen.Charging, charging = true) to WakeState.Listening,
            fine.copy(choice = WakeWhen.AppOpen) to WakeState.WaitsForApp,
            fine.copy(choice = WakeWhen.AppOpen, appOpen = true) to WakeState.Listening,
            fine.copy(choice = WakeWhen.Charging) to WakeState.WaitsForCharger,
            fine.copy(choice = WakeWhen.Charging, charging = true) to WakeState.Listening,
        )
        assertEquals(cases.map { it.second }, cases.map { WakeRules.state(it.first) })
    }

    @Test fun nothingStaysAwakeForAThingThatCannotStartByItself() {
        assertEquals(setOf(WakeState.Off, WakeState.NoMic, WakeState.NotAssistant, WakeState.NoPhrase), WakeState.entries.filter(WakeRules::gone).toSet())
    }

    @Test fun quietSpeechIsMadeLouderAndLoudSpeechIsLeftAlone() {
        fun peak(level: Int) = Loudness().let { l -> repeat(5) { l.pass(listOf(voice(level))) }; l.pass(listOf(voice(level))).single().max() }
        assertEquals(20_000 / 32_768f, peak(20_000), 0.001f)
        assertEquals("quiet", 3_535 / 32_768f, peak(300), 0.002f)
        assertTrue("nearly nothing stays nearly nothing", peak(2) < 0.002f)
        assertEquals(emptyList<FloatArray>(), Loudness().pass(emptyList()))
    }

    @Test fun aMicrophoneWithoutSoundIsSaidLast() {
        val s = WakeSituation(WakeWhen.Always, micAllowed = true, isAssistant = true, phraseUsable = true, silenced = true)
        assertEquals(WakeState.Silenced, WakeRules.state(s))
        assertEquals(WakeState.MicInUse, WakeRules.state(s.copy(inCall = true)))
    }

    private fun noise(level: Int) = ShortArray(1600) { (Random(it).nextInt(-level, level + 1)).toShort() }
    private fun voice(level: Int) = ShortArray(1600) { (sin(2 * PI * 200 * it / 16000) * level).toInt().toShort() }

    @Test fun aQuietRoomDoesNotReachTheModel() {
        val gate = SoundGate()
        assertEquals(0, (1..600).sumOf { gate.pass(noise(60)).size })
        val first = gate.pass(voice(3000))
        assertEquals("the sound just before comes along", 6, first.size)
        assertEquals(1, gate.pass(voice(3000)).size)
        val rest = (1..30).sumOf { gate.pass(noise(60)).size }
        assertTrue("$rest", rest in 10..13)
    }

    @Test fun aSteadyNoiseBecomesTheNewSilenceAndAVoiceStillGetsThrough() {
        val gate = SoundGate()
        repeat(900) { gate.pass(noise(900)) }
        assertEquals(emptyList<ShortArray>(), gate.pass(noise(900)))
        assertTrue(gate.pass(voice(5000)).isNotEmpty())
    }
}
