package com.shlok.ezer.core.safety.gate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretTextTest {
    @Test fun codesPasswordsAndKeysGetAStandIn() {
        for ((text, shown) in listOf(
            "482913 is your OTP. Do not share it" to "[code 1] is your OTP. Do not share it",
            "Your verification code is 4829" to "Your verification code is [code 1]",
            "OTP for Rs. 1500 is 482913" to "OTP for Rs. 1500 is [code 1]",
            "G-482913 is your Google verification code" to "G-[code 1] is your Google verification code",
            "Wifi password: hunter2go" to "Wifi password: [password 1]",
            "Use sk-abcdefghijklmnopqrstuv now" to "Use [key 1] now",
        )) {
            val s = SecretText()
            assertEquals(shown, s.hide(text))
            assertEquals(text, s.fill(shown))
        }
    }

    @Test fun ordinaryNumbersStay() {
        val s = SecretText()
        for (t in listOf("Booking code LG-4417", "Order 482913 was sent", "PIN 560001", "PIN code: 400001", "Zip code 90210", "Meet at 10:30 on 24.12.2026", "Total 1,500", "Forgot your password?",
            "Promo code: 12345", "Error code: 50012")) assertEquals(t, t, s.hide(t))
        assertFalse(s.any)
    }

    @Test fun aKnownCodeIsHiddenEverywhereAndKeepsItsName() {
        val s = SecretText().apply { code("482913"); code("2026") }
        assertEquals("[code 1]", s.hide("482913"))
        assertEquals("Field [code 1], not 1482913", s.hide("Field 482913, not 1482913"))
        assertEquals("A short one can be a year", "In 2026", s.hide("In 2026"))
        assertEquals("[code 2]", s.hide("2026"))
        assertTrue(s.holds("it is 482913") && s.holds("it is [code 1]") && !s.holds("it is 482914"))
    }

    @Test fun aStandInNobodyGaveStaysAsItIs() = assertEquals("see [code 7] and [note 1]", SecretText().apply { code("482913") }.fill("see [code 7] and [note 1]"))
}
