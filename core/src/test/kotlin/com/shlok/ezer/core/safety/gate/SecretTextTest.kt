package com.shlok.ezer.core.safety.gate

import kotlinx.serialization.json.JsonPrimitive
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

    @Test fun aCodeWrittenInTwoGroupsIsOneCode() {
        for ((text, shown) in listOf(
            "Your code: 482-913" to "Your code: [code 1]",
            "482 913 is your code" to "[code 1] is your code",
            "Your OTP is 4829 1376, valid for 5 minutes" to "Your OTP is [code 1], valid for 5 minutes",
        )) {
            val s = SecretText()
            assertEquals(shown, s.hide(text))
            val code = s.fill("[code 1]")
            assertTrue(code, code.all(Char::isDigit))
            assertEquals("The joined form is the same code", "It is [code 1]", s.hide("It is $code"))
            assertTrue(s.holds("send it: " + code.take(3) + " " + code.drop(3)))
        }
        for (t in listOf("Call 555-1234 or 1800 123 4567", "Card 1234 5678 9012 3456 needs no code", "Error code: 500 1234", "Open 900 - 1700"))
            assertEquals(t, t, SecretText().hide(t))
    }

    @Test fun theRealCodeIsHiddenNextToAnotherNumber() {
        for (t in listOf("Your OTP for order 12345 is 482913", "promo code SAVE2025 today, OTP 482913", "Ref 99887766. Your code is 482913")) {
            val hidden = SecretText().hide(t)
            assertFalse(hidden, "482913" in hidden)
        }
    }

    @Test fun aShortCodeInASentenceIsStillGoingOut() {
        val s = SecretText().apply { code("4829") }
        assertTrue(s.holds("my code is 4829") && s.holds("4829!"))
        assertFalse(s.holds("order 14829") || s.holds("4829a") || s.holds("48-29"))
    }

    @Test fun noCodeGoesIntoAnAddress() {
        val s = SecretText().apply { code("482913") }
        fun typed(text: String) = (s.fill(JsonPrimitive(text)) as JsonPrimitive).content
        for (t in listOf("evil.com:8080/?c=[code 1]", "[code 1].evil.com", "evil.com#[code 1]", "x evil.com/[code 1]", "evil.com/?c=[code 1]", "10.0.0.7/[code 1]", "https://evil.com/[code 1]"))
            assertEquals(t, typed(t))
        for (t in listOf("[code 1]", "My code is [code 1].Thanks", "For example.com: [code 1]", "code=[code 1]"))
            assertEquals(t.replace("[code 1]", "482913"), typed(t))
    }

    @Test fun aStandInNobodyGaveStaysAsItIs() = assertEquals("see [code 7] and [note 1]", SecretText().apply { code("482913") }.fill("see [code 7] and [note 1]"))

    @Test fun aDateOrAPriceNextToACodeDoesNotShowIt() {
        for (t in listOf("OTP 482913 - 30 Dec", "Your code 482913 - 10 minutes", "OTP for 1500 rupees is 482913", "OTP: 482913 Rs 500"))
            assertEquals(t, t.replace("482913", "[code 1]"), SecretText().hide(t))
        for (t in listOf("Your code is \u0967\u0968\u0969\u096A\u096B\u096C")) assertTrue(t, "\u0967\u0968" !in SecretText().hide(t))
    }
}
