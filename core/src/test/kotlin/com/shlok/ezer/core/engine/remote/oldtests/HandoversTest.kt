package com.shlok.ezer.core.engine.remote.oldtests

import com.shlok.ezer.core.engine.remote.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HandoversTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun handovers() = Handovers(tmp.root.resolve("desk/handover.json"))

    @Test fun oneWorksOnItAtATime() {
        val h = handovers()
        h.offer("c1")
        h.take("c1", "a", "Claude", 1)
        assertTrue(h.held("c1"))
        assertNull(h.state.value.offered)
        h.take("c1", "b", "ChatGPT", 2)
        assertEquals("ChatGPT", h.state.value.held.getValue("c1").label)
        assertTrue(h.lost("c1", "a"))
        assertFalse("told only once", h.lost("c1", "a"))
        h.giveBack("c1", "a")
        assertTrue("only the holder gives it back", h.held("c1"))
        h.giveBack("c1", "b")
        assertFalse(h.held("c1"))
        assertFalse(h.lost("c1", "b"))
    }

    @Test fun thePhoneAlwaysGetsItBackAndTheComputerHearsOfIt() {
        val h = handovers()
        assertFalse(h.takeBack("c1"))
        h.take("c1", "a", "Claude", 1)
        assertTrue(h.takeBack("c1"))
        assertFalse(h.held("c1"))
        assertTrue(handovers().lost("c1", "a"))
    }

    @Test fun takingItAgainIsNotLosingIt() {
        val h = handovers()
        h.take("c1", "a", "Claude", 1)
        h.takeBack("c1")
        h.take("c1", "a", "Claude", 2)
        assertFalse(h.lost("c1", "a"))
    }

    @Test fun itSurvivesARestartAndADamagedFile() {
        handovers().take("c1", "a", "Claude", 1)
        assertTrue(handovers().held("c1"))
        handovers().forget("c1")
        assertEquals(Handovers.State(), handovers().state.value)
        tmp.root.resolve("desk/handover.json").writeText("{")
        assertEquals(Handovers.State(), handovers().state.value)
    }
}
