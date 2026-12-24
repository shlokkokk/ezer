package com.shlok.ezer.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class OnDemandTest {
    @Test fun askingDoesNotCreate() {
        var made = 0
        val holder = OnDemand { made++; Any() }
        val value by holder
        assertNull(holder.orNull())
        assertEquals(0, made)
        val first = value
        assertSame(first, holder.orNull())
        assertSame(first, value)
        assertEquals(1, made)
    }
}
