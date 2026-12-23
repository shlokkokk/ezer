package com.shlok.ezer.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTicketsTest {

    @Test
    fun `a new request invalidates the old one`() {
        val tickets = PlaybackTickets()
        val first = tickets.begin()
        assertTrue(tickets.owns(first))
        val second = tickets.begin()
        assertFalse(tickets.owns(first))
        assertTrue(tickets.owns(second))
    }

    @Test
    fun `when the file write completes the old request callback is dropped`() {
        val tickets = PlaybackTickets()
        val staleWrite = tickets.begin()
        val freshWrite = tickets.begin()
        assertFalse(tickets.owns(staleWrite))
        assertTrue(tickets.owns(freshWrite))
    }

    @Test
    fun `after an active stop the old player callback is dropped`() {
        val tickets = PlaybackTickets()
        val playing = tickets.begin()
        tickets.invalidate()
        assertFalse(tickets.owns(playing))
        val next = tickets.begin()
        assertTrue(tickets.owns(next))
    }

    @Test
    fun `multiple callbacks within one generation all count`() {
        val tickets = PlaybackTickets()
        val ticket = tickets.begin()
        assertTrue(tickets.owns(ticket))
        assertTrue(tickets.owns(ticket))
    }
}
