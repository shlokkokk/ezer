package com.shlok.ezer.cap.web.cdp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LateReloadTest {
    @Test fun aPageThatWasJustOpenedIsLoadedAgain() =
        assertTrue(mayReload(handOperated = true, touched = false, pageAgeMs = 1_200))

    @Test fun aPageInUseIsLeftAlone() =
        assertFalse(mayReload(handOperated = true, touched = true, pageAgeMs = 1_200))

    @Test fun aPageThatIsBeingReadIsLeftAlone() =
        assertFalse(mayReload(handOperated = true, touched = false, pageAgeMs = 30_000))

    @Test fun aTabOfATaskIsAlwaysLoadedWithTheRightSettings() =
        assertTrue(mayReload(handOperated = false, touched = true, pageAgeMs = 30_000))
}
