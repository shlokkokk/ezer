package com.shlok.ezer.cap.phone.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClickFallbackTest {
    private val w = 1080
    private val h = 2400

    @Test fun picksSmallestClickableTargetContainingPoint() {
        val card = ClickFallback.Candidate("card", 0, 200, 1080, 600, label = "Repository card")
        val star = ClickFallback.Candidate("star", 900, 240, 1040, 360, label = "Star")
        assertEquals("star", ClickFallback.pickTarget(960, 300, w, h, listOf(card, star)))
    }

    @Test fun rejectsLargeContainerScrollableAndWebView() {
        val fullScreen = ClickFallback.Candidate("root", 0, 0, 1080, 2200, label = "Container")
        val tallPane = ClickFallback.Candidate("tall", 0, 0, 500, 1300, label = "HalfHeight")
        val list = ClickFallback.Candidate("list", 0, 200, 1080, 500, scrollable = true)
        val web = ClickFallback.Candidate("web", 0, 200, 1080, 500, webView = true)
        assertNull(ClickFallback.pickTarget(200, 300, w, h, listOf(fullScreen, tallPane, list, web)))
    }

    @Test fun outwardButtonsAreNotRetriedOnSecondChannel() {
        assertTrue(ClickFallback.mayBeOutward("Send", null))
        assertTrue(ClickFallback.mayBeOutward("Pay now", null))
        assertTrue(ClickFallback.mayBeOutward("delete", null))
        assertTrue(ClickFallback.mayBeOutward("confirm", null))
        assertTrue(ClickFallback.mayBeOutward("Submit", null))
        assertTrue(ClickFallback.mayBeOutward(null, "com.app:id/btn_send"))
        assertTrue(ClickFallback.mayBeOutward(null, "com.app:id/confirmButton"))

        assertFalse(ClickFallback.mayBeOutward("search", "com.github.android:id/search"))
        assertFalse(ClickFallback.mayBeOutward("Repositories", null))
        assertFalse(ClickFallback.mayBeOutward("Settings", "com.app:id/settings_tab"))

        assertTrue(ClickFallback.mayBeOutward("Send message to Alice Johnson", null))
        assertTrue(ClickFallback.mayBeOutward("Pay now ¥1,299.00 (shipping included¥12.00)", null))
        assertFalse(ClickFallback.mayBeOutward("Post-processing runs on every frame before it is shown", null, clickable = false))
        assertFalse(ClickFallback.mayBeOutward("follow our official account,weekly push of the latest open source projects and tool tutorials", null))

        val sendBtn = ClickFallback.Candidate("send", 800, 2100, 1040, 2220, label = "Send")
        assertNull(ClickFallback.pickTarget(900, 2160, w, h, listOf(sendBtn)))
    }

    
    @Test fun statefulTogglesAreNotRetriedOnSecondChannel() {
        assertTrue(ClickFallback.mayBeOutward("Favorite", null))
        assertTrue(ClickFallback.mayBeOutward("following", null))
        assertTrue(ClickFallback.mayBeOutward("like (12)", null))
        assertTrue(ClickFallback.mayBeOutward("mute", null))
        assertTrue(ClickFallback.mayBeOutward("Answer", null))
        assertTrue(ClickFallback.mayBeOutward("Follow", null))
        assertTrue(ClickFallback.mayBeOutward(null, "com.app:id/btn_follow"))
        assertTrue(ClickFallback.mayBeOutward(null, "com.app:id/likeButton"))

        assertFalse(ClickFallback.mayBeOutward("refresh", "com.app:id/refresh"))
        assertFalse(ClickFallback.mayBeOutward("Repositories", null))
    }
}
