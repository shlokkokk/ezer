package com.shlok.ezer.core.engine.proactive.oldtests

import com.shlok.ezer.core.engine.proactive.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnTextTest {
    private fun auth(s: String) = LearnText.authCode(LearnText.nfkc(s))

    @Test fun loginCodesUnderOtherNamesAreCaught() {
        listOf(
            "login code 482913", "login code482913", "login code:482913", "login code is 482913", "Your login code was 4829",
            "482913 is your login code", "auth code A-482913", "confirmation code 482 913", "login code 4 8 2 9 1 3",
            "login code \uFF14\uFF18\uFF12\uFF19\uFF11\uFF13", "security code 482913", "one-time code\uFF1A482913", "login code(482913)", "login code[482913]",
            "passcode abc12345", "パスワード: hunter2x", "비밀번호 1234", "contraseña: abc12345", "senha 482913", "пароль qwerty12",
            "セキュリティコード 482913", "인증번호 482913", "인증 코드: 482913",
            "código de verificación: 482913", "Código de verificação 482913",
            "Код подтверждения: 482913", "Kode verifikasi 482913", "رمز التحقق 482913", "کد تایید ۴۸۲۹۱۳",
        ).forEach { assertTrue(it, auth(it)) }
    }

    @Test fun aBareEnglishCodeIsCaughtUnlessTheWordBeforeSaysOtherwise() {
        listOf(
            "Login code: 482913", "Your code is 482913", "Your Example ID Code is: 482913", "sign-in code 482913",
            "Your chat code: 482-913", "482913 is your login code", "482913 is your Example verification code",
            "code 482913", "Code: 4829", "code is 4829",
        ).forEach { assertTrue(it, auth(it)) }
        listOf(
            "zip code 10001", "Postal code: 100080", "error code 5001", "QR code 1234", "promo code 2024",
            "code review 2026", "barcode 12345678", "decode 12345", "10001 is your zip code",
            "Advent of Code 2026", "Summer of Code 2026", "Code 2026 conference", "the code issue 12345",
        ).forEach { assertFalse(it, auth(it)) }
    }

    @Test fun codesThatAreNotCredentialsAndOrdinaryNumbersStay() {
        listOf(
            "pickup code 482913", "promo code 482913", "invite code 482913", "Scan the QR code for 5000 points", "zip code 100080", "page number 1024",
            "Received 3500 dollars", "Order ships in November 2026", "error code 5001", "phone number 4829", "Login code sent, valid for 5 minutes",
            "Confirm the 2026 sailing from the pier", "contraseña nueva enviada", "senha incorreta", "パスワード reset", "Passcode updated",
            "senha alterada em 12 de novembro", "contraseña cambiada el 12 de noviembre", "kata sandi diubah pada 12 November",
        ).forEach { assertFalse(it, auth(it)) }
    }

    @Test fun briefKeepsLinksAndLongNumbers() {
        val text = "Tracking no. SF1234567890, phone 138 1234 5678, details https://example.com/a"
        assertEquals(text, LearnText.brief(text))
    }

    @Test fun theWholeGateStillIncludesTheMainFilter() {
        assertTrue(LearnText.sensitive("verification code 482913"))
        assertTrue(LearnText.sensitive("login code 482913"))
        assertFalse(LearnText.sensitive("pickup code 482913"))
        assertFalse(LearnText.sensitive("Meeting at 15:30 on Friday"))
    }
}
