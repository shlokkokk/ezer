package com.shlok.ezer.voicecall

import com.shlok.ezer.core.engine.frontdesk.DeskEvent
import com.shlok.ezer.core.engine.frontdesk.DeskReport
import com.shlok.ezer.strings.EnglishStrings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VoiceCallCopyTest {

    @get:Rule val texts = EnglishStrings()

    @Test
    fun `each error type has its own copy`() {
        assertEquals("The voice credentials were rejected. Check the setup", voiceCallErrorText(VoiceCallError.Auth))
        assertEquals("Connection timed out. Try again", voiceCallErrorText(VoiceCallError.ConnectTimeout))
        assertEquals("The connection dropped", voiceCallErrorText(VoiceCallError.Disconnected))
        assertEquals("Too many requests. Try again shortly", voiceCallErrorText(VoiceCallError.RateLimited))
        assertEquals("The voice service ran into an error", voiceCallErrorText(VoiceCallError.Provider))
        assertEquals("No sound from the microphone", voiceCallErrorText(VoiceCallError.MicSilent))
        assertEquals("Another app is using the audio channel", voiceCallErrorText(VoiceCallError.AudioFocus))
        assertEquals("Playback failed", voiceCallErrorText(VoiceCallError.Playback))
        assertEquals("A phone call is in progress. Try again after it ends", voiceCallErrorText(VoiceCallError.Busy))
        assertEquals(VoiceCallError.entries.size, VoiceCallError.entries.map(::voiceCallErrorText).distinct().size)
    }

    @Test
    fun `each end reason has its own copy`() {
        assertEquals("Call ended", voiceCallEndText(EndReason.Hangup))
        assertEquals("Ended from the notification", voiceCallEndText(EndReason.Notification))
        assertEquals("A phone call came in, so the call ended", voiceCallEndText(EndReason.IncomingCall))
        assertEquals("No activity for 5 min, so the call ended", voiceCallEndText(EndReason.Idle, idleMinutes = 5))
        assertEquals("No activity for 5 min, so the call ended", voiceCallStatusText(VoiceCallState.Ended(EndReason.Idle, idleMinutes = 5)))
        assertEquals("Return to Ezer to continue", voiceCallEndText(EndReason.Background))
        assertEquals(EndReason.entries.size, EndReason.entries.map { voiceCallEndText(it, 5) }.distinct().size)
    }

    @Test
    fun `in-progress status word`() {
        assertEquals("Connecting…", voiceCallStatusText(VoiceCallState.Connecting))
        assertEquals("Checking the microphone…", voiceCallStatusText(VoiceCallState.MicCheck))
        assertEquals("Connected", voiceCallStatusText(VoiceCallState.Active(1_000L)))
        assertEquals("Call ended", voiceCallStatusText(VoiceCallState.Ended(EndReason.Hangup)))
        assertEquals("Connection timed out. Try again", voiceCallStatusText(VoiceCallState.Failed(VoiceCallError.ConnectTimeout, 1)))
    }

    @Test
    fun `the foreground report becomes one sentence,body cut at the limit`() {
        assertEquals("About book Japanese food: Done: seven o'clock for two", deskReportSpeech(DeskReport(DeskEvent.Succeeded("t1", "seven o'clock for two"), "book Japanese food")))
        assertEquals("About book Japanese food: Asking you: what time?", deskReportSpeech(DeskReport(DeskEvent.NeedsAnswer("t1", "what time?", null), "book Japanese food")))
        val long = deskReportSpeech(DeskReport(DeskEvent.Succeeded("t1", "j".repeat(5_000)), "book Japanese food"))
        assertTrue(long.length <= "About book Japanese food: Done: ".length + 1_800)
    }

    @Test
    fun `the result of a typed dispatch comes back locally`() {
        fun result(status: String) = buildJsonObject { put("status", status) }
        assertEquals("Working on it", typedDeskResult(result("started")))
        assertEquals("Working on it", typedDeskResult(result("queued")))
        assertEquals("Working on it", typedDeskResult(result("already_dispatched")))
        assertEquals("Could not finish it", typedDeskResult(result("failed")))
        assertEquals("Could not finish it", typedDeskResult(result("rejected")))
    }
}
