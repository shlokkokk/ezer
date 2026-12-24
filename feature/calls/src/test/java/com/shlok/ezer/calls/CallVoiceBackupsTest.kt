package com.shlok.ezer.calls

import com.shlok.ezer.calls.CallRuntime.CallProblem
import com.shlok.ezer.voice.CallRealtimeSession
import com.shlok.ezer.voice.LiveVoiceException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class CallVoiceBackupsTest {
    private val session = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CallRealtimeSession::class.java)) { _, _, _ -> null } as CallRealtimeSession
    private val log = mutableListOf<String>()

    private fun works(name: String) = PhoneVoice(name) { log += name; session }
    private fun refuses(name: String, kind: LiveVoiceException.Kind) = PhoneVoice(name) { log += name; throw LiveVoiceException(kind) }
    private fun hangs(name: String) = PhoneVoice(name) { log += name; awaitCancellation() }

    private suspend fun connect(now: () -> Long, vararg voices: PhoneVoice) =
        connectFirst(voices.toList(), now, onSwitch = { failed, next -> log += "$failed>$next" }, drop = { log += "drop" })

    @Test fun theMainVoiceAloneIsLeftInPeace() = runTest {
        assertSame(session, connect({ currentTime }, works("a"), works("b")))
        assertEquals(listOf("a"), log)
    }

    @Test fun aRefusedKeyMovesOnAtOnceAndLeavesNothingOpen() = runTest {
        assertSame(session, connect({ currentTime }, refuses("a", LiveVoiceException.Kind.AUTH), works("b")))
        assertEquals(listOf("a", "drop", "a>b", "b"), log)
        assertEquals(0L, currentTime)
    }

    @Test fun silenceMovesOnAfterFiveSecondsButNotForever() = runTest {
        try {
            connect({ currentTime }, hangs("a"), hangs("b"), works("c"))
            fail("a caller was kept waiting")
        } catch (e: CallProblem) {
            assertEquals(CallMsg.VOICE_CONNECT_TIMEOUT(), e.text)
        }
        assertEquals(listOf("a", "drop", "a>b", "b"), log)
        assertEquals(VOICE_BACKUPS_MS, currentTime)
    }

    @Test fun theLastErrorSaysWhyNothingWorked() = runTest {
        try {
            connect({ currentTime }, refuses("a", LiveVoiceException.Kind.AUTH), refuses("b", LiveVoiceException.Kind.RATE_LIMITED))
            fail()
        } catch (e: LiveVoiceException) {
            assertEquals(LiveVoiceException.Kind.RATE_LIMITED, e.kind)
        }
    }
}
