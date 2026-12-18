package com.shlok.ezer.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionDenialTest {
    private val single = PermissionDenial("p", "k", "android.permission.CAMERA")
    private val pair = PermissionDenial("p", "k", "a", "b")

    
    @Test fun neverDeniedIsNotBlockedEvenWithoutRationale() {
        assertFalse(single.isBlocked(denied = false) { false })
    }

    
    @Test fun deniedWithoutRationaleIsBlocked() {
        assertTrue(single.isBlocked(denied = true) { false })
    }

    
    @Test fun deniedWithRationaleCanStillAsk() {
        assertFalse(single.isBlocked(denied = true) { true })
    }

    
    @Test fun anyPermissionThatCanStillBeAskedUnblocks() {
        assertFalse(pair.isBlocked(denied = true) { it == "b" })
        assertTrue(pair.isBlocked(denied = true) { false })
    }
}
