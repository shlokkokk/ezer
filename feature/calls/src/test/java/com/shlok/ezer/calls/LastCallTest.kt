package com.shlok.ezer.calls

import android.telecom.DisconnectCause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LastCallTest {
    private fun end(cause: Int?, answered: Boolean = false, outgoing: Boolean = true) = callEnd(cause, answered, outgoing).code

    @Test fun anOutgoingCallNobodyPicksUpIsNotJustEnded() {
        listOf(DisconnectCause.REMOTE, DisconnectCause.CANCELED, DisconnectCause.LOCAL, DisconnectCause.OTHER, DisconnectCause.UNKNOWN, null)
            .forEach { assertEquals("$it", CallMsg.NOT_ANSWERED, end(it)) }
        assertEquals(CallMsg.DECLINED, end(DisconnectCause.REJECTED))
        assertEquals(CallMsg.BUSY, end(DisconnectCause.BUSY))
        assertEquals(CallMsg.FAILED, end(DisconnectCause.ERROR))
    }

    @Test fun aCallThatConnectedOrCameInEndsAsBefore() {
        assertEquals(CallMsg.ENDED, end(DisconnectCause.REMOTE, answered = true))
        assertEquals(CallMsg.ENDED, end(DisconnectCause.REMOTE, outgoing = false))
        assertEquals(CallMsg.MISSED, end(DisconnectCause.MISSED, outgoing = false))
    }

    @Test fun aTaskHearsWhetherAnybodyWasThere() {
        val none = LastCall("a", "100", CallDirection.OUTGOING, CallMsg.NOT_ANSWERED(), connected = false, seconds = null, spoke = false).json()
        assertEquals("false", none["connected"].toString())
        assertEquals("\"Not answered\"", none["result"].toString())
        assertFalse("seconds" in none)
        val talked = LastCall("b", null, CallDirection.OUTGOING, CallMsg.ENDED(), connected = true, seconds = 42, spoke = true).json()
        assertEquals("42", talked["seconds"].toString())
        assertEquals("true", talked["other_party_spoke"].toString())
        assertFalse("number" in talked)
    }
}
