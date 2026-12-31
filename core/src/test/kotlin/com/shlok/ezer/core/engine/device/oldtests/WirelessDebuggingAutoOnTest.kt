package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessDebuggingAutoOnTest {
    
    private inner class FakeSwitch {
        var on: Boolean? = false
        var revert = false
        var refuse = false
        var throws = false
        var writes = 0
        private var readsSinceWrite = 0

        fun read(): Boolean? {
            if (revert && on == true && ++readsSinceWrite > 1) on = false
            return on
        }

        fun write(): Boolean {
            writes++
            if (throws) throw SecurityException("denied")
            if (refuse) return false
            on = true
            readsSinceWrite = 0
            return true
        }
    }

    private val switch = FakeSwitch()
    private var wants = true
    private var canWrite = true
    private var usable = true
    private var clock = 0L

    private fun TestScope.autoOn() = WirelessAutoOn(
        wants = { wants }, canWrite = { canWrite }, usable = { usable }, read = switch::read, write = switch::write,
        now = { clock + testScheduler.currentTime },
    )

    @Test
    fun decideNeedsConsentPermissionAndWifi() {
        fun d(wants: Boolean = true, canWrite: Boolean = true, wifi: Boolean = true, blocked: AutoOnBlock? = null, writes: Int = 0, since: Long = Long.MAX_VALUE, usable: Boolean = true) =
            WirelessAutoOn.decide(wants, canWrite, wifi, blocked, writes, since, usable)

        assertEquals(AutoOnGate.Act, d())
        assertEquals(AutoOnGate.Skip(AutoOnSkip.Declined), d(wants = false, blocked = AutoOnBlock.NotAllowedHere, wifi = false))
        assertEquals(AutoOnGate.Skip(AutoOnSkip.NoPermission), d(canWrite = false))
        assertEquals(AutoOnGate.Skip(AutoOnSkip.Unsupported), d(usable = false))
        assertEquals(AutoOnGate.Skip(AutoOnSkip.NoWifi), d(wifi = false))
        AutoOnBlock.entries.forEach { assertEquals(AutoOnGate.Skip(AutoOnSkip.Blocked), d(blocked = it)) }
        assertEquals(AutoOnGate.Skip(AutoOnSkip.Blocked), d(writes = WirelessAutoOn.MAX_WRITES))
    }

    @Test
    fun writesAreSpacedOutWithBackoff() {
        assertEquals(
            listOf(0L, 10_000L, 20_000L, 40_000L),
            (0..3).map(WirelessAutoOn::gapAfter),
        )
        assertEquals(300_000L, WirelessAutoOn.gapAfter(30))
        assertEquals(AutoOnGate.Wait(6_000), WirelessAutoOn.decide(true, true, true, null, 1, 4_000))
        assertEquals(AutoOnGate.Act, WirelessAutoOn.decide(true, true, true, null, 1, 10_000))
    }

    @Test
    fun turnsOnAndStaysOnOnAnAllowedNetwork() = runTest {
        val a = autoOn()
        assertEquals(AutoOnGate.Act, a.gate(wifi = true))
        assertTrue(a.turnOn())
        assertEquals(true, switch.on)
        assertNull(a.blocked.value)
        assertFalse(a.writing)
        assertTrue(a.gate(wifi = true) is AutoOnGate.Wait)
    }

    @Test
    fun revertedBySystemStopsUntilReset() = runTest {
        switch.revert = true
        val a = autoOn()
        assertFalse(a.turnOn())
        assertEquals(AutoOnBlock.NotAllowedHere, a.blocked.value)
        assertEquals(false, switch.on)
        clock += 3_600_000
        assertEquals(AutoOnGate.Skip(AutoOnSkip.Blocked), a.gate(wifi = true))
        assertEquals(1, switch.writes)

        a.reset()
        assertNull(a.blocked.value)
        assertEquals(AutoOnGate.Act, a.gate(wifi = true))
    }

    @Test
    fun refusedWriteStops() = runTest {
        switch.refuse = true
        val a = autoOn()
        assertFalse(a.turnOn())
        assertEquals(AutoOnBlock.Refused, a.blocked.value)

        a.reset()
        switch.refuse = false
        switch.throws = true
        assertFalse(a.turnOn())
        assertEquals(AutoOnBlock.Refused, a.blocked.value)
        assertEquals("denied", a.refusal)
        assertFalse(a.writing)
        a.reset()
        assertNull(a.refusal)
    }

    @Test
    fun givesUpAfterTooManyWritesWithoutTheHelper() = runTest {
        val a = autoOn()
        repeat(WirelessAutoOn.MAX_WRITES) {
            clock += 3_600_000
            assertEquals(AutoOnGate.Act, a.gate(wifi = true))
            assertTrue(a.turnOn())
            switch.on = false
        }
        clock += 3_600_000
        assertEquals(AutoOnGate.Skip(AutoOnSkip.Blocked), a.gate(wifi = true))
        assertEquals(AutoOnBlock.GaveUp, a.blocked.value)
        a.reset()
        assertEquals(AutoOnGate.Act, a.gate(wifi = true))
    }

    @Test
    fun consentOffNeverWrites() = runTest {
        wants = false
        val a = autoOn()
        assertEquals(AutoOnGate.Skip(AutoOnSkip.Declined), a.gate(wifi = true))
        assertEquals(0, switch.writes)
    }

    @Test
    fun unsupportedPhoneNeverWrites() = runTest {
        usable = false
        val a = autoOn()
        assertEquals(AutoOnGate.Skip(AutoOnSkip.Unsupported), a.gate(wifi = true))
        assertEquals(0, switch.writes)
    }
}
