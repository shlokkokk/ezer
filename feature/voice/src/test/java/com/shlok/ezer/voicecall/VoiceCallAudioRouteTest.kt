package com.shlok.ezer.voicecall

import com.shlok.ezer.voicecall.RouteDevice.Bluetooth
import com.shlok.ezer.voicecall.RouteDevice.Earpiece
import com.shlok.ezer.voicecall.RouteDevice.Speaker
import com.shlok.ezer.voicecall.RouteDevice.Wired
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCallAudioRouteTest {

    private val sdks = listOf(30, 31)

    
    private fun assertRoute(
        expected: RouteDevice,
        available: List<RouteDevice>,
        speakerRequested: Boolean?,
    ) {
        for (sdk in sdks) {
            assertEquals(
                "available=$available speakerRequested=$speakerRequested sdk=$sdk",
                expected,
                chooseRoute(available, sdk, speakerRequested),
            )
        }
    }

    @Test
    fun speakerOnly_withoutRequest_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker), speakerRequested = false)
    }

    @Test
    fun speakerOnly_withRequest_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker), speakerRequested = true)
    }

    @Test
    fun earpiece_withoutRequest_picksEarpiece() {
        assertRoute(Earpiece, listOf(Speaker, Earpiece), speakerRequested = false)
    }

    @Test
    fun earpiece_withRequest_picksSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece), speakerRequested = true)
    }

    @Test
    fun wired_withoutRequest_picksWired() {
        assertRoute(Wired, listOf(Speaker, Earpiece, Wired), speakerRequested = false)
    }

    @Test
    fun wired_withRequest_picksSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece, Wired), speakerRequested = true)
    }

    @Test
    fun bluetooth_withoutRequest_picksBluetooth() {
        assertRoute(Bluetooth, listOf(Speaker, Earpiece, Bluetooth), speakerRequested = false)
    }

    @Test
    fun bluetooth_withRequest_picksSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece, Bluetooth), speakerRequested = true)
    }

    @Test
    fun allPresent_withoutRequest_picksWired() {
        assertRoute(Wired, listOf(Speaker, Earpiece, Wired, Bluetooth), speakerRequested = false)
    }

    @Test
    fun allPresent_withRequest_picksSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece, Wired, Bluetooth), speakerRequested = true)
    }

    @Test
    fun noPrivateDevice_withoutRequest_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker), speakerRequested = false)
    }

    @Test
    fun noEarpiece_wiredAndBluetooth_picksWired() {
        assertRoute(Wired, listOf(Speaker, Wired, Bluetooth), speakerRequested = false)
    }

    @Test
    fun emptyAvailable_fallsBackToSpeaker() {
        assertRoute(Speaker, emptyList(), speakerRequested = false)
        assertRoute(Speaker, emptyList(), speakerRequested = true)
    }

    @Test
    fun speakerRequested_butSpeakerUnavailable_fallsBackToPrivate() {
        assertRoute(Earpiece, listOf(Earpiece), speakerRequested = true)
        assertRoute(Wired, listOf(Earpiece, Wired), speakerRequested = true)
    }

    @Test
    fun orderOfAvailableListDoesNotMatter() {
        assertRoute(Wired, listOf(Bluetooth, Wired, Earpiece, Speaker), speakerRequested = false)
        assertRoute(Bluetooth, listOf(Earpiece, Bluetooth, Speaker), speakerRequested = false)
    }

    @Test
    fun auto_withWired_picksWiredOverEverything() {
        assertRoute(Wired, listOf(Speaker, Earpiece, Wired, Bluetooth), speakerRequested = null)
    }

    @Test
    fun auto_withBluetooth_picksBluetooth() {
        assertRoute(Bluetooth, listOf(Speaker, Earpiece, Bluetooth), speakerRequested = null)
    }

    @Test
    fun auto_withEarpieceOnly_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece), speakerRequested = null)
    }

    @Test
    fun auto_withoutSpeaker_fallsBackToEarpiece() {
        assertRoute(Earpiece, listOf(Earpiece), speakerRequested = null)
    }

    @Test
    fun auto_speakerOnly_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker), speakerRequested = null)
        assertRoute(Speaker, emptyList(), speakerRequested = null)
    }
}
