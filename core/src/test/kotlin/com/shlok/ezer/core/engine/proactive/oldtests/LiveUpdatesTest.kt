package com.shlok.ezer.core.engine.proactive.oldtests

import com.shlok.ezer.core.engine.proactive.*

import com.shlok.ezer.core.engine.proactive.LiveUpdates.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdatesTest {
    private val t0 = 1_000_000_000L
    private fun post(key: String, at: Long, text: String, silent: Boolean = true, category: String? = null, pkg: String = "com.maps") =
        NoticeRecord(key, pkg, at, "Title", text, category = category, silent = silent)

    @Test fun notificationsTheUserDealtWithOneByOneAreNotCountedAsOneBeingReposted() {
        val live = LiveUpdates()
        repeat(6) { i ->
            assertEquals(Verdict.Normal, live.observe(post("shared", t0 + i * 10_000L, "Thing $i")))
            live.ended("shared")
        }
        val other = LiveUpdates()
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive),
            (0 until 4).map { i -> other.observe(post("shared", t0 + i * 10_000L, "Thing $i")) })
        other.ended("shared")
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive, Verdict.Live),
            (5 until 10).map { i -> other.observe(post("shared", t0 + i * 2_500L + 60_000L, "Turn right in ${i} m")) })
        other.ended("nothing")
    }

    @Test fun aSilentNotificationRepostedEveryFewSecondsIsAStatusDisplay() {
        val live = LiveUpdates()
        val verdicts = (0 until 40).map { i -> live.observe(post("nav", t0 + i * 2_500L, "Turn right in ${300 - i * 5} m")) }
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive), verdicts.take(4))
        assertTrue(verdicts.drop(4).all { it == Verdict.Live })
        assertEquals(Verdict.Live, live.observe(post("nav", t0 + 39 * 2_500L + LiveUpdates.QUIET_MS - 1, "Arriving near the destination")))
        val later = t0 + 40 * 2_500L + 3 * LiveUpdates.QUIET_MS
        assertEquals(Verdict.Normal, live.observe(post("nav", later, "A new one")))
        assertEquals(Verdict.Normal, live.observe(post("promo", t0 + 10_000L, "Coupon received", pkg = "com.shop")))
    }

    @Test fun spacedOutUpdatesAreOrdinaryNotifications() {
        val live = LiveUpdates()
        assertTrue((0 until 30).all { live.observe(post("order", t0 + it * 25_000L, "Order status $it")) == Verdict.Normal })
    }

    @Test fun aNotificationThatAlertsNeedsFarMoreReposts() {
        val live = LiveUpdates()
        val verdicts = (0 until 14).map { live.observe(post("ticker", t0 + it * 4_000L, "Time $it", silent = false)) }
        assertTrue(verdicts.take(LiveUpdates.LOUD_POSTS - 1).all { it == Verdict.Normal })
        assertEquals(Verdict.BecameLive, verdicts[LiveUpdates.LOUD_POSTS - 1])
        assertEquals(Verdict.Live, verdicts.last())
        val slower = LiveUpdates()
        assertTrue((0 until 60).all { slower.observe(post("x", t0 + it * 6_000L, "Time $it", silent = false)) == Verdict.Normal })
    }

    @Test fun conversationsAreNeverTreatedAsStatusDisplays() {
        val styled = { at: Long -> NoticeRecord("c", "com.chat", at, "g", "One line", listOf(NoticeMessage("A", "One line", at)), conversation = true, silent = true) }
        val byCategory = { at: Long -> post("m", at, "Alex Chen: One line", category = "msg") }
        val shaped = { at: Long -> NoticeRecord("q", "com.chat.other", at, "g", "One line", sender = "A", group = true, silent = true) }
        for (make in listOf(styled, byCategory, shaped)) {
            val live = LiveUpdates()
            assertTrue((0 until 50).all { live.observe(make(t0 + it * 1_000L)) == Verdict.Normal })
        }
    }

    @Test fun readingTheSamePostAgainDoesNotCount() {
        val live = LiveUpdates()
        repeat(20) { assertEquals(Verdict.Normal, live.observe(post("nav", t0, "Turn right in 300 m"))) }
        assertEquals(Verdict.Normal, live.observe(post("nav", t0 + 1_000L, "Turn right in 290 m")))
    }

    @Test fun onlyTheMostRecentKeysAreRemembered() {
        val live = LiveUpdates(capacity = 2)
        repeat(3) { live.observe(post("a", t0 + it * 1_000L, "a$it")) }
        live.observe(post("b", t0, "b"))
        live.observe(post("c", t0, "c"))
        assertEquals(Verdict.Normal, live.observe(post("a", t0 + 3_000L, "a3")))
    }
}
