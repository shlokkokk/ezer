package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SensitiveFilterTest {
    @Test fun passwordWithDigitsHit() {
        assertEquals("password", SensitiveFilter.hit("Payment password is 123456"))
        assertNotNull(SensitiveFilter.hit("door passcode: 8866"))
        assertNotNull(SensitiveFilter.hit("123456 is my password"))
        assertNull(SensitiveFilter.hit("When the user forgets a password they contact support"))
    }

    @Test fun verificationCodeHit() {
        assertNotNull(SensitiveFilter.hit("verification code 4821"))
        assertNotNull(SensitiveFilter.hit("credit card CVV is 1234"))
        assertNotNull(SensitiveFilter.hit("PIN: 0000"))
    }

    @Test fun idNumberHit() {
        assertEquals("id_number", SensitiveFilter.hit("my ID 11010519491231002X"))
        assertEquals("id_number", SensitiveFilter.hit("ID number 440308199001011239"))
    }

    @Test fun idFormatWithBadDateOrCheckDigitNotId() {
        assertNotEquals("id_number", SensitiveFilter.hit("order no. 440308199001011234"))
        assertNotEquals("id_number", SensitiveFilter.hit("order no. 110105194913310021"))
    }

    @Test fun fullWidthAndSpacedDigitsHit() {
        assertNotNull(SensitiveFilter.hit("verification code 1 2 3 4"))
        assertNotNull(SensitiveFilter.hit("payment password is \uFF11\uFF12\uFF13\uFF14\uFF15\uFF16"))
        assertEquals("id_number", SensitiveFilter.hit("ID \uFF11\uFF11\uFF10\uFF11\uFF10\uFF15\uFF11\uFF19\uFF14\uFF19\uFF11\uFF12\uFF13\uFF11\uFF10\uFF10\uFF12\uFF38"))
    }

    @Test fun pinAndOtpNeedDigits() {
        assertNotNull(SensitiveFilter.hit("otp 552211"))
        assertNull(SensitiveFilter.hit("pin this note to the top"))
        assertNull(SensitiveFilter.hit("PIN: abcd"))
    }

    @Test fun luhnCardHit() {
        assertEquals("card_number", SensitiveFilter.hit("card number 4111111111111111"))
        assertEquals("card_number", SensitiveFilter.hit("card number 4111 1111 1111 1111"))
        assertEquals("card_number", SensitiveFilter.hit("card number 6222020200112233446"))
    }

    @Test fun nonLuhnLongNumberNotHit() {
        assertNull(SensitiveFilter.hit("order number 4111111111111112"))
    }

    @Test fun phoneAndAddressAllowed() {
        assertNull(SensitiveFilter.hit("my phone number 13800138000"))
        assertNull(SensitiveFilter.hit("ship to 100 Midtown Road, Brooklyn"))
        assertNull(SensitiveFilter.hit("The user's friend is saved as \"Buddy\" in WhatsApp, birthday 1960-05-01"))
        assertNull(SensitiveFilter.hit("The user pinned the 2024 plan in notes"))
    }

    @Test fun apiKeyHit() {
        assertEquals("api_key", SensitiveFilter.hit("key is sk-" + "a1B2c3D4e5F6g7H8i9J0k1L2"))
    }

    @Test fun englishVariantsHit() {
        assertNotNull(SensitiveFilter.hit("my password is hunter2"))
        assertNotNull(SensitiveFilter.hit("Passcode: 7788"))
        assertNotNull(SensitiveFilter.hit("the verification code was 552211"))
        assertNotNull(SensitiveFilter.hit("security code 998"+"7"))
    }

    @Test fun passwordWithSymbolsHit() {
        assertEquals("password", SensitiveFilter.hit("WiFi password is P@ssw0rd!"))
        assertNotNull(SensitiveFilter.hit("password is Abc@1234"))
        assertNotNull(SensitiveFilter.hit("password is my_pass123"))
        assertNotNull(SensitiveFilter.hit("password is 'qwe!123'"))
        assertNotNull(SensitiveFilter.hit("P@ssw0rd! is my password"))
        assertNotNull(SensitiveFilter.hit("my password is C0rr3ct!Horse"))
    }

    @Test fun quotedPasswordHit() {
        assertNotNull(SensitiveFilter.hit("email password is \"abc12345\""))
    }

    @Test fun symbolRulesDoNotFlagDescriptions() {
        assertNull(SensitiveFilter.hit("password must be 12-32 characters"))
        assertNull(SensitiveFilter.hit("password is n/a"))
        assertNull(SensitiveFilter.hit("password is \$DB_PASSWORD"))
        assertNull(SensitiveFilter.hit("password is <your-password>"))
        assertNull(SensitiveFilter.hit("My password can't be reset online"))
    }

    
    @Test fun symbolPasswordInAnyQuoteHit() {
        val quotes = listOf("\"" to "\"", "'" to "'", "“" to "”", "‘" to "’")
        val secrets = listOf("abc!12345", "Ezer_2024", "Home-5G#88", "p@ss-123", "zz!9yy8")
        for ((open, close) in quotes) for (secret in secrets) {
            val q = "$open$secret$close"
            for (text in listOf("password is $q", "WiFi password is $q", "email password: $q", "my password is $q", "password: $q", "${q} is my password")) {
                assertEquals(text, "password", SensitiveFilter.hit(text))
            }
        }
    }

    
    @Test fun placeholdersAreNotPasswords() {
        val placeholders = listOf(
            "\$DB_PASSWORD", "\${WIFI_PASS}", "<your-password>", "<hidden>", "%WIFI_PASS%", "{{wifi_password}}", "[REDACTED]", "******",
        )
        for (p in placeholders) for (text in listOf("password is $p", "WiFi password: $p", "password: $p", "my password is $p")) {
            assertNull(text, SensitiveFilter.hit(text))
        }
    }

    
    @Test fun digitOnlyRangesAreDescriptions() {
        for (text in listOf("password must be 12-32 characters", "password is 1-2-3 characters", "password is 8~16 characters", "password is 6/8 characters", "password is 8-64 characters")) {
            assertNull(text, SensitiveFilter.hit(text))
        }
    }
}
