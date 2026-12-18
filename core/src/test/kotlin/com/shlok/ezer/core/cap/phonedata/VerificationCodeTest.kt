package com.shlok.ezer.core.cap.phonedata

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
}
