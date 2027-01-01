package com.shlok.ezer.ui

import android.content.Intent
import com.shlok.ezer.contracts.AppIntentExtras
import org.junit.Assert.assertEquals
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

    private fun read(vararg extras: Pair<String, Any>): MainRequest = extras.toMap().let { all ->
        MainRequest.read({ all[it] as? String }, { all[it] as? Boolean ?: false })
    }

    @Test fun anIntentAsksOnlyForWhatItNames() {
        assertEquals(MainRequest(), read())
        assertEquals(MainRequest(conversation = "c1"), read("open_conversation" to "c1"))
        assertEquals(MainRequest(calls = true, callHistoryId = "k1"), read("open_calls" to true, "call_history_id" to "k1"))
        assertEquals(MainRequest(callStandby = true), read("open_call_standby" to true))
        assertEquals(MainRequest(teach = true, teachGoal = "order tea"), read(AppIntentExtras.EXTRA_OPEN_TEACH to true, "teach_goal" to "order tea"))
        assertEquals(MainRequest(capsuleSettings = true), read("open_capsule_settings" to true))
        assertEquals(MainRequest(draftText = "hello"), read("draft_text" to "hello"))
        assertEquals(MainRequest(newChat = true), read("new_chat" to true))
        assertEquals(MainRequest(update = true), read("open_update" to true))
    }

    @Test fun aValueWithoutItsPageAndEmptyTextAreNoRequest() {
        assertEquals(MainRequest(), read("call_history_id" to "k1", "teach_goal" to "order tea"))
        assertEquals(MainRequest(), read("open_conversation" to " ", "draft_text" to "\n"))
    }

    @Test fun nothingElseGetsThrough() {
        assertEquals(MainRequest(), read("open_voice_call" to true, "open_settings" to "Root", "route" to "DeveloperOptions", "goal" to "send money"))
    }
}
