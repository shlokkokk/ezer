package com.shlok.ezer.ui

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageRequestsTest {
    private val tap = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    private val recents = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY

    @Test fun aFreshTapOpensItsPage() {
        assertTrue(PageRequests.openPages(restored = false, intentFlags = tap))
        assertTrue(PageRequests.takeShare(restored = false, shareHandled = false, isShare = true, intentFlags = tap))
    }

    @Test fun aRebuiltPageDoesNotOpenItAgain() {
        assertFalse(PageRequests.openPages(restored = true, intentFlags = tap))
        assertFalse(PageRequests.openPages(restored = true, intentFlags = recents))
    }

    @Test fun returningFromRecentsDoesNotRepeatAnOldRequest() {
        assertFalse(PageRequests.openPages(restored = false, intentFlags = recents))
        assertFalse(PageRequests.takeShare(restored = false, shareHandled = false, isShare = true, intentFlags = recents))
    }

    @Test fun anUnfinishedShareGoesOnAfterARebuild() {
        assertTrue(PageRequests.takeShare(restored = true, shareHandled = false, isShare = true, intentFlags = tap))
        assertTrue(PageRequests.takeShare(restored = true, shareHandled = false, isShare = true, intentFlags = recents))
        assertFalse(PageRequests.takeShare(restored = true, shareHandled = true, isShare = true, intentFlags = tap))
        assertFalse(PageRequests.takeShare(restored = true, shareHandled = false, isShare = false, intentFlags = tap))
    }
}
