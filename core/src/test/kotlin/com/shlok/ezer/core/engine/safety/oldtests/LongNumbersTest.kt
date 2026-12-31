package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.gate.*

import com.shlok.ezer.core.safety.verify.Grounding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import kotlin.random.Random

/** Texts from a screen or a web page can be of any length. None of them may break a check. */
class LongNumbersTest {
    @Test fun groupsAreTakenOutAsBefore() {
        for ((text, plain) in listOf("1,234,567" to "1234567", "12,34,567" to "1234567", "Rs. 1,500.50" to "Rs. 1500.50", "1,2,3" to "1,2,3", "1234,56" to "1234,56", "a,bcd" to "a,bcd",
            "1,234,567,89" to "1234567,89", "5,000, 6,000" to "5000, 6000", ",123" to ",123", "" to "", "1,234," to "1234,")) assertEquals(text, plain, MoneyText.withoutGrouping(text))
        val pattern = Regex("(?<=[0-9]),(?=(?:[0-9]{2,3},)*[0-9]{3}(?![0-9]))")
        val random = Random(7)
        repeat(20_000) {
            val t = (1..random.nextInt(1, 18)).map { "0123456789,,,,. x".random(random) }.joinToString("")
            assertEquals(t, t.replace(pattern, ""), MoneyText.withoutGrouping(t))
        }
    }

    @Test fun thousandsOfCommasBreakNothing() {
        val long = "1" + ",000".repeat(5_000)
        assertEquals(15_001, MoneyText.withoutGrouping(long).length)
        assertNotNull(Grounding.check("sum", "It is 5", listOf("1,".repeat(20_000) + "1"), java.time.LocalDate.of(2026, 1, 1)))
        assertNotNull(Grounding.check("sum", "It is 5 [@e1" + ", @e2".repeat(5_000) + "]", listOf("5"), java.time.LocalDate.of(2026, 1, 1)))
    }
}
