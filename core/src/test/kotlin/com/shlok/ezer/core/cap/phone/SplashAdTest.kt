package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.SkipNode
import com.shlok.ezer.core.screen.uistate.SkipScan
import com.shlok.ezer.core.screen.uistate.SplashMemory
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashAdTest {
    private val corner = listOf(820, 40, 960, 80)
    private fun node(text: String, b: List<Int> = corner, id: String? = null) = SkipNode(7, text, id, b, 960, 144)
    private class Frame(val scan: SkipScan, val content: Int)
    private fun scan(vararg n: SkipNode, pkg: String? = "com.shop") = SkipScan(pkg, n.toList(), 1080, 2400)
    private fun frame(vararg n: SkipNode, content: Int = 3) = Frame(scan(*n), content)

    @Test fun recognisesCommonSkipLabels() {
        listOf("Skip", "Skip 3", "3s Skip", "Skip ad 5", "5 | Skip", "Skip(3)", "Skip", "Skip Ad", "SKIP 5s", "SKIP", "Close ad", "3 Close")
            .forEach { assertTrue(it, SplashAd.isSkipText(it)) }
        listOf("Skip this step and keep reading the article", "Close", "Go now", "Ad", "Tap to open the details page or a third-party app", "Skip intro", "")
            .forEach { assertFalse(it, SplashAd.isSkipText(it)) }
    }

    @Test fun picksSmallSkipButtonOrUnlabelledSkipIdOnTheLaunchedApp() {
        assertEquals("Skip 3", SplashAd.pick(scan(node("Tap to open the details page", listOf(100, 850, 900, 900)), node("Skip 3")), "com.shop")?.text)
        assertEquals("com.shop:id/tt_splash_skip_btn", SplashAd.pick(scan(node("", id = "com.shop:id/tt_splash_skip_btn")), "com.shop")?.id)
        assertNull(SplashAd.pick(scan(node("Skip"), pkg = "com.other"), "com.shop"))
        assertNull(SplashAd.pick(scan(node("Skip", listOf(0, 800, 999, 999))), "com.shop"))
    }

    @Test fun ocrFindsSkipDrawnOutsideTheTree() {
        val t = SplashAd.findInText(listOf(VisibleTextLine("Logo", listOf(300, 400, 700, 500)), VisibleTextLine("Skip 4", corner)), 1080, 2400)!!
        assertEquals("ocr", t.how)
        assertEquals(890 * 1079 / 999, t.x)
    }

    
    private class Memory : SplashMemory {
        val saved = mutableMapOf<String, List<String>>()
        override fun ids(pkg: String) = saved[pkg].orEmpty()
        override fun remember(pkg: String, id: String) { saved[pkg] = (listOf(id) + ids(pkg)).distinct() }
    }

    private class SplashScreen(private val frames: MutableList<Frame>, private val ocr: List<VisibleTextLine>? = null, private val clickWorks: Boolean = true,
        override val splashMemory: SplashMemory = SplashMemory.None) :
        ScreenPort by FakeScreen() {
        
        val asked = mutableListOf<List<String>>()
        val clicks = mutableListOf<Int>()
        val taps = mutableListOf<String>()
        var done = false
        val home = Frame(SkipScan("com.shop", emptyList(), 1080, 2400), 40)
        private var cur = frames.first()
        override suspend fun openApp(packageName: String, cold: Boolean) = ActionResult.Ok()
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan {
            asked += ids
            cur = if (done) home else if (frames.size > 1) frames.removeAt(0) else frames.first()
            return cur.scan
        }
        override suspend fun pageContent(cap: Int) = cur.content
        override suspend fun clickSkip(key: Int): Boolean { clicks += key; if (clickWorks) done = true; return true }
        override suspend fun readVisibleText() = if (done) null else ocr
        override suspend fun tapXY(x: Int, y: Int): ActionResult { taps += "$x $y"; done = true; return ActionResult.Ok() }
        override suspend fun tapSkip(x: Int, y: Int): Boolean { tapXY(x, y); return true }
    }

    private suspend fun launch(s: ScreenPort) = toolDispatcher(s).execute(Part.ToolCall("l", "phone_launch_app", """{"package":"com.shop"}"""))

    @Test fun launchSkipsTheSplashAdWithAnAccessibilityClick() = runTest {
        val s = SplashScreen(mutableListOf(frame(), frame(), frame(node("Skip 5"))))
        assertEquals(1, launch(s).content["splashAdSkipped"]!!.jsonPrimitive.content.toInt())
        assertEquals(listOf(7), s.clicks)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun clickIgnoredFallsBackToAGesture() = runTest {
        val s = SplashScreen(mutableListOf(frame(node("Skip 5"))), clickWorks = false)
        launch(s)
        assertEquals(listOf("960 144"), s.taps)
    }

    @Test fun launchWithoutAdTapsNothing() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 40)))
        assertNull(launch(s).content["splashAdSkipped"])
        assertTrue(s.clicks.isEmpty() && s.taps.isEmpty())
    }

    @Test fun nothingLooksForAnAdOnceTheTaskIsOver() = runTest {
        for (ended in listOf(false, true)) {
            val s = SplashScreen(mutableListOf(frame(content = 40))); val tools = toolDispatcher(s)
            tools.execute(Part.ToolCall("l", "phone_launch_app", """{"package":"com.shop"}"""))
            val before = s.asked.size
            if (ended) tools.taskEnded()
            testScheduler.advanceTimeBy(500)
            assertEquals(ended, s.asked.size == before)
            if (!ended) tools.taskEnded()
        }
    }

    @Test fun launchUsesOcrWhenTheTreeIsBlind() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 1)), ocr = listOf(VisibleTextLine("Skip", corner)))
        assertEquals(1, launch(s).content["splashAdSkipped"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun launchStillSucceedsWhenReadingTheScreenTextFails() = runTest {
        val s = object : ScreenPort by SplashScreen(mutableListOf(frame(content = 1))) {
            override suspend fun readVisibleText(): List<VisibleTextLine>? = throw IllegalStateException("text recognition failed")
        }
        val r = launch(s).content
        assertEquals(r.toString(), "true", r["ok"]?.jsonPrimitive?.content)
        assertNull(r["splashAdSkipped"])
    }

    @Test fun backgroundWatchTapsAnAdThatShowsUpAfterHandover() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 40), frame(content = 40), frame(node("3 Skip"), content = 40)))
        val seen = mutableListOf<SplashAd.Target>()
        SplashAdSkipper.watch(this, s, "com.shop") { seen += it }.join()
        assertEquals(listOf(7), s.clicks)
        assertEquals(1, seen.size)
    }

    @Test fun backgroundWatchEndsQuietlyWhenABlockedAppComesToTheFront() = runTest {
        var probes = 0
        val port = com.shlok.ezer.core.engine.screen.access.AppAccessScreenPort(
            SplashScreen(mutableListOf(frame(content = 40))),
            com.shlok.ezer.core.device.access.AppAccessPolicy {
                com.shlok.ezer.core.device.access.AppAccessState(blocked = setOf("com.landing"))
            },
            packages = { listOf(if (++probes > 2) "com.landing" else "com.shop") },
        )
        var uncaught: Throwable? = null
        val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.test.StandardTestDispatcher(testScheduler) +
                kotlinx.coroutines.CoroutineExceptionHandler { _, e -> uncaught = e },
        )
        SplashAdSkipper.watch(scope, port, "com.shop").join()
        assertTrue(probes > 2)
        assertNull(uncaught)
    }

    @Test fun aSkipButtonThatWorkedIsRememberedAndAskedForFirstNextTime() = runTest {
        val memory = Memory()
        val id = "com.shop:id/tt_splash_skip_btn"
        launch(SplashScreen(mutableListOf(frame(), frame(node("", id = id))), splashMemory = memory))
        assertEquals(listOf(id), memory.ids("com.shop"))
        val next = SplashScreen(mutableListOf(frame(node("", id = id))), splashMemory = memory)
        launch(next)
        assertEquals(listOf(id), next.asked.first())
    }

    @Test fun aTapThatLandsInAnotherAppIsNotRemembered() = runTest {
        val memory = Memory()
        val s = SplashScreen(mutableListOf(frame(node("Skip", id = "com.shop:id/ad_banner"))), splashMemory = memory)
        launch(object : ScreenPort by s {
            var tapped = false
            override suspend fun clickSkip(key: Int): Boolean { tapped = true; return true }
            override suspend fun skipScan(thorough: Boolean, ids: List<String>) =
                if (tapped) SkipScan("com.landing", emptyList(), 1080, 2400) else s.skipScan(thorough, ids)
        })
        assertTrue(memory.saved.isEmpty())
    }

    @Test fun aUiChangeWakesTheNextLookupEarly() = runTest {
        val changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
        val wake = SplashAdSkipper.Waker(backgroundScope, changes)
        val start = testScheduler.currentTime
        backgroundScope.launch { kotlinx.coroutines.delay(60); changes.emit(Unit) }
        wake.next(1_000)
        assertTrue(testScheduler.currentTime - start <= 60 + SplashAdSkipper.MIN_GAP_MS)
        wake.close()
    }
}
