package com.shlok.ezer.ui.components

import com.shlok.ezer.ui.components.OwnerCheckRules.Next
import org.junit.Assert.assertEquals
import org.junit.Test

class OwnerCheckRulesTest {
    private var now = 1_000L
    private val rules = OwnerCheckRules { now }

    @Test fun lookingAtSeveralKeysAsksOnce() {
        assertEquals(Next.Prompt, rules.next(hasLock = true, always = false))
        rules.checked()
        now += OwnerCheckRules.STAYS_MS - 1
        assertEquals(Next.Go, rules.next(hasLock = true, always = false))
        assertEquals("A choice is asked for every time", Next.Prompt, rules.next(hasLock = true, always = true))
        now += 1
        assertEquals(Next.Prompt, rules.next(hasLock = true, always = false))
    }

    @Test fun aPhoneWithoutScreenLockIsNotLockedOut() {
        assertEquals(Next.OfferLock, rules.next(hasLock = false, always = false))
        rules.goesWithoutLock = true
        assertEquals(Next.Go, rules.next(hasLock = false, always = false))
        assertEquals(Next.OfferLock, rules.next(hasLock = false, always = true))
        assertEquals("With a lock it counts again", Next.Prompt, rules.next(hasLock = true, always = false))
    }
}
