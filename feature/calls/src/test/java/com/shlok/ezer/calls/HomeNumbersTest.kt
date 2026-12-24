package com.shlok.ezer.calls

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNumbersTest {
    private val before = CallPolicy.homeNumbers

    @After fun restore() { CallPolicy.homeNumbers = before }

    private fun india(country: () -> String? = { "in" }, clock: () -> Long = { 0 }) = HomeNumbers(country, clock) { number, c ->
        val digits = number.trimStart('0')
        "+91$digits".takeIf { c == "IN" && digits.length == 10 }
    }

    @Test fun aNumberFromHomeIsTheSameCallerWithAndWithoutItsCountry() {
        CallPolicy.homeNumbers = india()
        val config = CallConfig(enabled = true, autoAnswer = true, credentialsConfigured = true, incomingScope = IncomingScope.LIST,
            allowedIncomingNumbers = setOf("98765 43210"))
        for (caller in listOf("+919876543210", "09876543210", "0091 98765 43210", "9876543210")) {
            assertTrue(caller, CallPolicy.callerAllowed(config, caller))
            assertTrue(caller, CallPolicy.isBypassed(config.copy(bypassIncomingNumbers = setOf("+91 98765 43210")), caller))
        }
        for (other in listOf("+929876543210", "9876543211", "76543210", "139")) assertFalse(other, CallPolicy.callerAllowed(config, other))
    }

    @Test fun elevenDigitsAreNotReadAsAChineseNumberElsewhere() {
        CallPolicy.homeNumbers = HomeNumbers({ "US" }) { number, _ -> "+$number".takeIf { number.length == 11 } }
        assertEquals("+13055551234", CallPolicy.incomingMatchKey("1 305 555 1234"))
        assertEquals("+8613800138000", CallPolicy.incomingMatchKey("+86 138 0013 8000"))
    }

    @Test fun aSimThatAppearsLaterIsNoticed() {
        var now = 0L
        var country: String? = ""
        val home = india({ country }, { now })
        assertFalse(home.elsewhere)
        country = "in"
        assertTrue(home.elsewhere)
        country = "cn"
        assertTrue(home.elsewhere)
        now += 60_000
        assertFalse(home.elsewhere)
    }
}
