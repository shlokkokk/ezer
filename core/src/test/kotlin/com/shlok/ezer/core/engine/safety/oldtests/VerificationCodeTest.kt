package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.gate.*
import com.shlok.ezer.core.engine.safety.gate.VerificationCode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodeTest {
    
    @Test
    fun findsCodeNextToTheKeyword() {
        assertEquals("482913", VerificationCode.find("[Amazon] Your verification code is 482913, used to sign in, valid for 5 minutes."))
        assertEquals("7731", VerificationCode.find("[Some Bank] Your one-time code is: 7731. Do not share it."))
        assertEquals("590214", VerificationCode.find("590214 is your sign-in verification code, valid for 10 minutes [Uber Eats]"))
        assertEquals("123456", VerificationCode.find("Your verification code is 123456. It expires in 10 minutes."))
        assertEquals("88231", VerificationCode.find("G-88231 is your Google code."))
        assertNull(VerificationCode.find("[Courier] Your package is in locker 12, pick it up at building 3."))
    }

    
    @Test
    fun prefersTheNumberByTheKeywordOverOtherNumbers() {
        assertEquals("246810", VerificationCode.find("[Chase] Sign-in verification code 246810 for the account ending 1234, valid in 2025."))
    }

    @Test fun aCodeInTwoGroupsIsReadWithoutTheGap() {
        assertEquals("482913", VerificationCode.find("Your verification code is 482-913."))
        assertEquals("482913", VerificationCode.find("482 913 is your login code"))
        assertEquals("482913", VerificationCode.find("Code 482913. Questions? 1800 123 4567"))
    }

    @Test fun anotherNumberInTheMessageIsNotTheCode() {
        for (t in listOf("Your code. Ref 99887766. 482913", "promo code SAVE2025 today, OTP 482913", "Your OTP for order 12345 is 482913", "OTP for card ending 1234 is 482913",
            "Use promo code 20255 or not. Your login code: 482913", "482913 is your OTP. Ref: 99887766", "Transaction ID 12345678, OTP 482913"))
            assertEquals(t, "482913", VerificationCode.find(t))
        assertEquals("A number that stands alone is still taken", "12345", VerificationCode.find("Code for order 12345"))
    }

    @Test fun thePriceInABankMessageIsNotTheCode() {
        assertEquals("482913", VerificationCode.find("OTP for Rs. 1500 at Amazon is 482913. Do not share it."))
        assertEquals("482913", VerificationCode.find("OTP for INR 12500.00 is 482913"))
        assertEquals("482913", VerificationCode.find("Rs.1500 OTP is 482913"))
        assertEquals("482913", VerificationCode.find("482913 is the OTP for your payment of ₹2500"))
    }

    @Test fun aNumberAfterTheCodeDoesNotHideIt() {
        for (t in listOf("OTP 482913 - 30 Dec 2026", "Code 482913 - 10 minutes", "Your login code is 482913 2026-12-30 10:15", "482913 5 min valid, your OTP", "Step 2 - your code 482913", "Order 2 - 482913 is your OTP",
            "Your code is 482913 Rs 500 will be charged", "482913 $20 payment, your OTP"))
            assertEquals(t, "482913", VerificationCode.find(t))
        assertEquals("4821", VerificationCode.find("OTP 4821 2026-12-30"))
    }

    @Test fun aPriceIsNotTheCodeHoweverItIsWritten() {
        for (t in listOf("OTP for 1500 rupees is 482913", "OTP for 1500 Rs. is 482913", "OTP for 1500/- is 482913", "OTP for INR  12500 is 482913", "OTP for Rs.\u00A01500 is 482913", "Code for 2500\u20AC: 482913", "OTP for USD 1500 is 482913"))
            assertEquals(t, "482913", VerificationCode.find(t))
    }

    @Test fun aCardOrPhoneNumberHoldsNoCode() {
        for (t in listOf("code for card 4111 1111 1111 1111", "code: call 98765 43210", "code 4111-1111-1111-1111", "code +91 98765 43210"))
            assertNull(t, VerificationCode.find(t))
    }
}
