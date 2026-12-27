package com.shlok.ezer.frontdesk

import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.Handovers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TakeoverTest {
    @get:Rule val tmp = TemporaryFolder()
    private val claude = ExternalDesk.Caller("a", "Claude")

    private class Work(val stopsAfter: Int) : ChatWork {
        var asked = 0
        override fun busy(conversation: String) = asked < stopsAfter
        override fun stop(conversation: String) { asked++ }
    }

    private fun handovers() = Handovers(tmp.root.resolve("handover.json"))

    @Test fun ezerStopsBeforeTheComputerGetsIt() = runBlocking {
        val h = handovers()
        val work = Work(stopsAfter = 3)
        assertEquals(Takeover.Result.Yours, Takeover(h, work) { false }.take("c", claude, 5_000))
        assertFalse(work.busy("c"))
        assertTrue(h.held("c"))
    }

    @Test fun whileEzerCannotStopTheComputerDoesNotGetIt() = runBlocking {
        val h = handovers()
        assertEquals(Takeover.Result.StillBusy, Takeover(h, Work(Int.MAX_VALUE)) { false }.take("c", claude, 300))
        assertFalse(h.held("c"))
    }

    @Test fun aComputerThatHangsUpWhileItWaitsDoesNotKeepIt() = runBlocking {
        val h = handovers()
        val taking = async { Takeover(h, Work(Int.MAX_VALUE)) { false }.take("c", claude, 60_000) }
        while (!h.held("c")) delay(10)
        taking.cancelAndJoin()
        assertFalse(h.held("c"))
    }

    @Test fun theWaitStaysBelowWhatTheClientWasFoundToTake() {
        assertEquals(3_750L, Takeover.waitMs(3_750))
        assertEquals(20_000L, Takeover.waitMs(20_000))
        assertEquals("A user who pressed stop does not make it impossible", 3_000L, Takeover.waitMs(300))
    }

    @Test fun theUserWhoWritesOnThePhoneMeanwhileWins() = runBlocking {
        val h = handovers()
        var writing = true
        val taking = async { Takeover(h, Work(0)) { writing }.take("c", claude, 5_000) }
        while (!h.held("c")) delay(10)
        h.takeBack("c")
        writing = false
        assertEquals(Takeover.Result.TakenBack, taking.await())
        assertFalse(h.held("c"))
    }
}
