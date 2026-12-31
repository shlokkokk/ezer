package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.SkipNode
import com.shlok.ezer.core.screen.uistate.SkipScan
import com.shlok.ezer.core.screen.uistate.SplashMemory
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashAdSkipperTest {
    /** A screen at each moment: the app in front, the button on it, how much else there is. */
    private class Shown(val from: Long, val app: String, val button: String, val content: Int)

    private class Phone(private val scope: TestScope, private val shown: List<Shown>, private val picture: String? = null, private val clicks: Boolean = true) : ScreenPort by FakeScreen() {
        private val closed = HashSet<String>()
        val did = ArrayList<String>()
        val remembered = ArrayList<String>()
        var scans = 0
        private val now get() = shown.last { it.from <= scope.testScheduler.currentTime }
        override val splashMemory = object : SplashMemory {
            override fun ids(pkg: String) = emptyList<String>()
            override fun remember(pkg: String, id: String) { remembered += id }
        }
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan {
            scans++
            val nodes = now.takeIf { it.button.isNotEmpty() && it.button !in closed }?.let { listOf(SkipNode(7, it.button, "a:id/${it.button}", listOf(800, 40, 900, 80), 5, 6)) }
            return SkipScan(now.app, nodes.orEmpty(), 1000, 2000)
        }
        override suspend fun pageContent(cap: Int) = now.content
        override suspend fun clickSkip(key: Int): Boolean { did += "click"; if (clicks) closed += now.button; return true }
        override suspend fun tapSkip(x: Int, y: Int): Boolean { did += "tap $x $y"; closed += now.button; return true }
        override suspend fun readVisibleText() = picture?.let { delay(300); listOf(VisibleTextLine(it, listOf(800, 40, 900, 80))) }
    }

    private suspend fun TestScope.run(phone: Phone) = SplashAdSkipper.run(phone, "app", time = testScheduler.timeSource).tapped

    @Test fun anAdThatOnlyAFingerClosesCountsOnce() = runTest {
        val phone = Phone(this, listOf(Shown(0, "app", "Skip", 3)), clicks = false)
        assertEquals(listOf("Skip"), run(phone).map { it.label })
        assertEquals(listOf("click", "tap 5 6"), phone.did)
        assertEquals(listOf("a:id/Skip"), phone.remembered)
    }

    @Test fun threeAdsAreClosedAndNoFourth() = runTest {
        val phone = Phone(this, listOf(Shown(0, "app", "Skip", 3), Shown(900, "app", "Skip 2", 3), Shown(1_800, "app", "Skip 3", 3), Shown(2_700, "app", "Skip 4", 3)))
        assertEquals(3, run(phone).size)
        assertEquals(3, phone.did.size)
    }

    @Test fun theAppItselfEndsTheWait() = runTest {
        assertEquals(emptyList<Any>(), run(Phone(this, listOf(Shown(0, "app", "", 40)))))
        assertTrue("$currentTime", currentTime in 600L..800L)
    }

    @Test fun nothingIsPressedInAnotherApp() = runTest {
        val phone = Phone(this, listOf(Shown(0, "other", "Skip", 40)), picture = "Skip")
        assertEquals(emptyList<Any>(), run(phone))
        assertEquals(emptyList<String>(), phone.did)
        assertTrue(currentTime <= SplashAdSkipper.MAX_MS)
    }

    @Test fun aPictureIsReadTwiceAtMost() = runTest {
        val phone = Phone(this, listOf(Shown(0, "app", "", 2)), picture = "Skip 4")
        val found = run(phone)
        assertTrue(found.size in 1..2 && found.all { it.how == "ocr" })
        // The middle of 800 to 900 and 40 to 80, out of 999, on a screen of 1000 by 2000.
        assertEquals("tap 850 120", phone.did.first())
    }

    @Test fun aScreenThatCannotBeReadCostsNoTime() = runTest {
        assertEquals(emptyList<Any>(), SplashAdSkipper.run(FakeScreen(), "app", time = testScheduler.timeSource).tapped)
        assertEquals(0, currentTime)
    }

    @Test fun theWatchEndsWithItsTimeAndWithItsJob() = runTest {
        val phone = Phone(this, listOf(Shown(0, "app", "", 40)))
        SplashAdSkipper.watch(this, phone, "app").join()
        assertEquals(SplashAdSkipper.WATCH_MS, currentTime)
        val job = SplashAdSkipper.watch(this, phone, "app")
        delay(500)
        job.cancel()
        val seen = phone.scans
        delay(2_000)
        assertEquals(seen, phone.scans)
    }

    @Test fun aLateAdIsClosedBesideTheTaskButOnlyTwo() = runTest {
        val phone = Phone(this, listOf(Shown(0, "app", "", 40), Shown(800, "app", "Skip", 40), Shown(2_000, "app", "3s Skip", 40), Shown(3_000, "app", "Close ad", 40)))
        val seen = ArrayList<String>()
        launch { SplashAdSkipper.watch(this, phone, "app") { seen += it.label } }.join()
        assertEquals(listOf("Skip", "3s Skip"), seen)
        assertEquals(2, phone.did.size)
    }

    @Test fun onlyButtonsThatSaySkipAndNothingElse() {
        for (yes in listOf("Skip", "SKIP \u203A", "\u00D7 Skip", "Skip\u2026", "Skip ads (12)", "12s|Skip", "Close ad")) assertTrue(yes, SplashAd.isSkipText(yes))
        for (no in listOf("Skip login", "Skip 123", "Close", "Ad", "Skipper", "", "Don't skip", "Skip" + " ".repeat(80) + "3")) assertFalse(no, SplashAd.isSkipText(no))
    }
}
