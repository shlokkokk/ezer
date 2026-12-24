package com.shlok.ezer.voice

import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionEventsTest {
    /** The loudness of the microphone comes in on another thread while the result is handed out. */
    @Test fun nothingComesAfterTheResult() {
        val rounds = 20_000
        val sessions = List(rounds) { SessionEvents() }
        val start = CyclicBarrier(2)
        val levels = thread {
            for (out in sessions) {
                start.await(20, TimeUnit.SECONDS)
                repeat(20) { out.send(SpeechEvent.Level(0.5f)) }
            }
        }
        for (out in sessions) {
            start.await(20, TimeUnit.SECONDS)
            out.finish(SpeechEvent.Final("done"))
        }
        levels.join()
        val late = sessions.count { out ->
            runBlocking { withTimeout(5_000) { out.flow.toList() } }.last() != SpeechEvent.Final("done")
        }
        assertEquals("sessions with something after the result", 0, late)
    }
}
