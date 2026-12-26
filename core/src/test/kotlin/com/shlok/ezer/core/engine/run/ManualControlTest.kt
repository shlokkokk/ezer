package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualControlTest {
    @Test
    fun beginTimeoutReturnsToAutomaticWithoutBumpingVersion() = runBlocking {
        val mc = ManualControl()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val action = async {
            mc.automatic {
                entered.complete(Unit)
                release.await()
                "done"
            }
        }
        entered.await()

        val initialVersion = mc.version
        val began = mc.begin(timeoutMs = 50L)
        assertFalse(began)
        assertEquals(ManualControl.State.Automatic, mc.state.value)
        assertEquals(initialVersion, mc.version)

        release.complete(Unit)
        assertEquals("done", action.await())
    }

    @Test
    fun beginAndEndTransitionStatesAndBumpVersion() = runBlocking {
        val mc = ManualControl()
        val session = ManualControl.Session()
        val v0 = mc.version

        assertTrue(mc.begin(timeoutMs = 500L, session = session))
        assertEquals(ManualControl.State.Manual, mc.state.value)
        assertEquals(v0 + 1, mc.version)

        val userRan = mc.userInput(session) { "tap" }
        assertEquals("tap", userRan)
        assertNull(mc.userInput(ManualControl.Session()) { "wrong-session" })

        mc.end(session)
        assertEquals(ManualControl.State.Automatic, mc.state.value)
        assertEquals(v0 + 2, mc.version)
    }

    @Test
    fun stalePlanThrowsInterruptedAfterManualHandoff() = runBlocking {
        val mc = ManualControl()
        var threw = false
        try {
            mc.plan {
                val session = ManualControl.Session()
                assertTrue(mc.begin(500L, session))
                mc.end(session)
                mc.automatic { "should-not-run" }
            }
        } catch (_: ManualControl.Interrupted) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun reconfigureBumpsVersionOnlyWhenChangedAndRespectsClosed() = runBlocking {
        val mc = ManualControl()
        val v0 = mc.version
        assertFalse(mc.reconfigure { false })
        assertEquals(v0, mc.version)
        assertTrue(mc.reconfigure { true })
        assertEquals(v0 + 1, mc.version)

        mc.close()
        assertEquals(ManualControl.State.Closed, mc.state.value)
        assertFalse(mc.reconfigure { true })
    }

    @Test
    fun concurrentAutomaticAndBeginSerializeCleanly() = runBlocking {
        val mc = ManualControl()
        val running = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()

        val autoJob = async {
            mc.automatic {
                running.complete(Unit)
                finish.await()
            }
        }
        running.await()
        val session = ManualControl.Session()
        val beginJob = async { mc.begin(timeoutMs = 2_000L, session = session) }
        delay(30)
        assertEquals(ManualControl.State.Requesting, mc.state.value)
        finish.complete(Unit)
        autoJob.await()
        assertTrue(beginJob.await())
        assertEquals(ManualControl.State.Manual, mc.state.value)
        mc.end(session)
        assertEquals(ManualControl.State.Automatic, mc.state.value)
    }

    @Test
    fun cancellingInFlightAutomaticReleasesActiveActionSlot() = runBlocking {
        val mc = ManualControl()
        val entered = CompletableDeferred<Unit>()
        val job = async {
            mc.automatic {
                entered.complete(Unit)
                delay(60_000)
            }
        }
        entered.await()
        job.cancel()
        try {
            job.await()
        } catch (_: CancellationException) {
            // expected
        }
        val session = ManualControl.Session()
        assertTrue(mc.begin(timeoutMs = 500L, session = session))
        assertEquals(ManualControl.State.Manual, mc.state.value)
        mc.end(session)
        assertEquals(ManualControl.State.Automatic, mc.state.value)
    }

    @Test
    fun cancellingBeginWhileRequestingRollsBackToAutomatic() = runBlocking {
        val mc = ManualControl()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val autoJob = async {
            mc.automatic {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()
        val beginJob = async { mc.begin(timeoutMs = 10_000L) }
        delay(30)
        assertEquals(ManualControl.State.Requesting, mc.state.value)
        beginJob.cancel()
        try {
            beginJob.await()
        } catch (_: CancellationException) {
            // expected
        }
        assertEquals(ManualControl.State.Automatic, mc.state.value)
        release.complete(Unit)
        autoJob.await()
    }

    @Test
    fun sessionCancelWakesBeginBeforeTimeout() = runBlocking {
        val mc = ManualControl()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val autoJob = async {
            mc.automatic {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()
        val session = ManualControl.Session()
        val startMs = System.currentTimeMillis()
        val beginJob = async { mc.begin(timeoutMs = 10_000L, session = session) }
        delay(30)
        session.cancel()
        assertFalse(beginJob.await())
        val elapsed = System.currentTimeMillis() - startMs
        assertTrue("Expected fast wakeup, took ${elapsed}ms", elapsed < 2_000L)
        assertEquals(ManualControl.State.Automatic, mc.state.value)
        release.complete(Unit)
        autoJob.await()
    }

    @Test
    fun cancellingReconfigureWhileRequestingRollsBackToAutomatic() = runBlocking {
        val mc = ManualControl()
        val inside = CompletableDeferred<Unit>()
        val reconfigJob = async {
            mc.reconfigure {
                inside.complete(Unit)
                delay(60_000)
                true
            }
        }
        inside.await()
        assertEquals(ManualControl.State.Requesting, mc.state.value)
        reconfigJob.cancel()
        try {
            reconfigJob.await()
        } catch (_: CancellationException) {
            // expected
        }
        assertEquals(ManualControl.State.Automatic, mc.state.value)
    }
}
