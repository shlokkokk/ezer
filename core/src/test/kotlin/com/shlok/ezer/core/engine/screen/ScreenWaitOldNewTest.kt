package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.screen.uistate.WebInfo
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.Until
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.screen.uistate.ElementContext as OldContext
import com.shlok.ezer.core.screen.uistate.Pace as OldPace
import com.shlok.ezer.core.screen.uistate.PlacePace as OldPlacePace
import com.shlok.ezer.core.screen.uistate.ScreenMap as OldMap
import com.shlok.ezer.core.screen.uistate.UntilWait as OldWait

class ScreenWaitOldNewTest {
    private val r = Random(21)
    private val made = MadeUpScreens(r)

    @Test fun handsMoveAsBefore() = repeat(20_000) {
        val seed = r.nextInt(); val a = r.nextLong(-5, 50); val b = r.nextLong(-5, 50); val (x, y, z) = List(3) { r.nextDouble(0.0, 900.0) to r.nextDouble(0.0, 900.0) }; val t = r.nextDouble()
        assertEquals(OldPace.pick(Random(seed), a..b), Pace.pick(Random(seed), a..b)); assertEquals(OldPace.pick(Random(seed), a.toInt()..b.toInt()), Pace.pick(Random(seed), a.toInt()..b.toInt()))
        val bow = Pace.bow(Random(seed), x.first, t, z.first); assertEquals(OldPace.bow(Random(seed), x.first, t, z.first), bow, 1e-9)
        for (to in listOf(x, y)) OldPace.control(x, to, bow).let { o -> val n = Pace.control(x, to, bow); assertEquals(o.first, n.first, 1e-9); assertEquals(o.second, n.second, 1e-9) }
        OldPace.bezier(x, y, z, t).let { o -> val n = Pace.bezier(x, y, z, t); assertEquals(o.first, n.first, 1e-9); assertEquals(o.second, n.second, 1e-9) }
        assertEquals(OldPace.ease(t), Pace.ease(t), 1e-12)
        for (id in listOf("careful", "Careful", "")) assertEquals(OldPlacePace.of(id).name, PlacePace.of(id).name)
    }

    @Test fun rowsAreAsBefore() = repeat(40_000) {
        val s = made.screen(); for (e in s.elements) assertEquals("$e\n$s", OldContext.row(e, s), ElementContext.row(e, s))
    }

    @Test fun textReadFromThePictureFindsItsControlAsBefore() {
        var links = 0
        fun node(depth: Int, within: List<Int>): UiTreeNode {
            val b = if (r.nextInt(6) == 0) made.box(r.nextInt(999), r.nextInt(999), r.nextInt(900), r.nextInt(900)) else within.let { (l, t, rr, bb) -> val x = r.nextInt(l, maxOf(l + 1, (l + rr) / 2)); val y = r.nextInt(t, maxOf(t + 1, (t + bb) / 2)); listOf(x, y, r.nextInt(x, maxOf(x + 1, rr + 1)), r.nextInt(y, maxOf(y + 1, bb + 1))) }
            return UiTreeNode("View", if (r.nextInt(30) == 0) listOf(1, 2) else b, ref = if (r.nextInt(3) > 0) "@e${r.nextInt(99)}" else null, clickable = r.nextInt(3) > 0, enabled = r.nextInt(6) > 0, secret = r.nextInt(12) == 0, longClickable = r.nextInt(9) == 0, scrollable = r.nextInt(9) == 0,
                children = if (depth > 2) emptyList() else List(r.nextInt(3)) { node(depth + 1, b.takeIf { it.size == 4 } ?: within) })
        }
        repeat(60_000) {
            val windows = List(r.nextInt(3)) { i -> UiWindowTree(i + 5, listOf("application", "system", "input_method").random(r), r.nextInt(3), null, "a.b", true, true, List(r.nextInt(1, 3)) { node(0, listOf(0, 0, 999, 999)) }) }
            val s = ScreenSnapshot("x", "a.b", emptyList(), 1000, 2000, windows = windows)
            val ocr = List(r.nextInt(5)) { VisibleTextLine("t", if (r.nextInt(30) == 0) listOf(1) else made.box(r.nextInt(999), r.nextInt(999), r.nextInt(200), r.nextInt(60)), listOf(null, 0.1f).random(r)) }
            val new = TextLinks.json(s, ocr); if (new != null) links++
            assertEquals("${ocr.map { "${it.bounds}${it.confidence}" }}\n" + windows.joinToString("\n") { "${it.id} ${it.layer} ${it.type} ${show(it.nodes)}" } + "\n", OldMap.json(s, ocr)?.toString(), new?.toString())
        }
        assertTrue("$links", links > 5_000)
    }

    private fun show(n: List<UiTreeNode>): String = n.joinToString(" ") { "[${it.bounds} ${it.ref} ${if (it.clickable) "C" else ""}${if (it.enabled) "" else "off"}${if (it.secret) "S" else ""}${if (it.longClickable) "L" else ""} ${show(it.children)}]" }

    @Test fun waitingEndsAsBefore() {
        val names = listOf("Done", "done now", "Loading", "x")
        val ends = HashSet<String?>()
        fun screen(): ScreenSnapshot? {
            if (r.nextInt(12) == 0) return null
            val web = if (r.nextInt(4) == 0) WebInfo(listOf("https://a.example/", "https://a.example/done").random(r), "A", "t", 200, dialog = if (r.nextInt(3) == 0) PageDialog(PageDialog.ALERT, "hi") else null) else null
            val pkg = listOf("a.b", "a.b", "a.b", "c.d", null).random(r)
            return ScreenSnapshot("x", pkg, List(r.nextInt(3)) { made.element().copy(name = names.random(r)) }, 1000, 2000, web = web,
                windows = List(r.nextInt(3)) { UiWindowTree(r.nextInt(3), listOf("application", "application", "system", "input_method").random(r), it, null, listOf("a.b", "a.b", "c.d", null).random(r), true, true, emptyList()) })
        }
        repeat(20_000) {
            val first = screen(); val calm = r.nextBoolean()
            val frames = listOf(0L to first) + List(r.nextInt(4)) { r.nextLong(9_000) to if (calm) first?.copy(elements = first.elements.map { e -> e.copy(name = names.random(r)) }) else screen() }.sortedBy { it.first }
            val until = Until(names.random(r).takeIf { r.nextBoolean() }, names.random(r).takeIf { r.nextInt(3) == 0 }, listOf("a.b", "c.d", "/done").random(r).takeIf { r.nextInt(3) == 0 }, false, listOf(0L, 100, 3_000, 8_000).random(r))
            val steer = if (r.nextInt(4) == 0) r.nextLong(9_000) else Long.MAX_VALUE; val calmAt = r.nextLong(6_000); val slow = listOf(0L, 50, 300).random(r); val changing = r.nextBoolean()
            fun run(new: Boolean): String {
                var result = ""
                runTest {
                    val now = { currentTime }
                    val log = StringBuilder()
                    val port = object : ScreenPort by FakeScreen() {
                        override suspend fun waitStable(timeoutMs: Long): Boolean { log.append("s$timeoutMs "); val rest = calmAt - now(); delay(rest.coerceIn(0, timeoutMs)); return rest <= timeoutMs }
                        override suspend fun awaitChange(timeoutMs: Long): Boolean { log.append("c$timeoutMs "); val next = frames.map { it.first }.filter { changing && it > now() }.minOrNull(); val d = (next ?: Long.MAX_VALUE) - now(); delay(d.coerceIn(0, timeoutMs)); return d <= timeoutMs }
                    }
                    val read: suspend () -> ScreenSnapshot? = { log.append("r "); delay(slow); frames.last { it.first <= now() }.second }
                    val o = if (new) UntilWait(port, read, now) { now() >= steer }.run(until) else OldWait(port, read, now) { now() >= steer }.run(until)
                    ends += o.stopped ?: "met"
                    result = "$o at ${now()} $log"
                }
                return result
            }
            val old = run(false)
            val new = run(true)
            assertEquals("$until steer=$steer calm=$calmAt slow=$slow\n" + frames.joinToString("\n") { (t, s) -> "$t: ${s?.packageName} ${s?.elements?.map { (if (it.secret) "S:" else "") + it.name }} ${s?.web?.url} ${s?.web?.dialog} ${s?.windows?.map { "${it.id}${it.type}${it.packageName}" }}" } + "\n", old, new)
        }
        assertEquals(setOf("met", "new_message", "timeout", "popup", "system_dialog", "app_switched"), ends)
    }

    /** Before, a calm screen used up all looks at once: 3 seconds were over after 850 ms. */
    @Test fun aCalmScreenIsWaitedOnForTheWholeTime() = runTest {
        val e = made.element().copy(secret = false)
        fun screen(name: String) = ScreenSnapshot("x", "a.b", listOf(e.copy(name = name)), 1000, 2000)
        val now = { currentTime }
        var calmAt = 0L
        val port = object : ScreenPort by FakeScreen() {
            override suspend fun waitStable(timeoutMs: Long): Boolean { val rest = calmAt - now(); delay(rest.coerceIn(0, timeoutMs)); return rest <= timeoutMs }
            override suspend fun awaitChange(timeoutMs: Long): Boolean { delay(timeoutMs); return false }
        }
        suspend fun wait(until: Until, calm: Long, doneAt: Long): Pair<String, Long> {
            val start = now(); calmAt = start + calm
            return UntilWait(port, { delay(50); screen(if (now() - start >= doneAt) "Done" else "Loading") }, now) { false }.run(until).let { (it.stopped ?: "met") to it.waitedMs }
        }
        val until = Until(appears = "Done", stable = true, timeoutMs = 3_000)
        assertEquals("met" to 1_200L, wait(until, 0, 1_000))
        assertEquals("met" to 2_050L, wait(until, 2_000, 0))
        assertEquals("timeout", wait(until, 0, 9_000).first)
        wait(until, 9_000, 0).let { assertEquals("timeout", it.first); assertTrue("$it", it.second in 3_000..3_300) }
        assertEquals("met" to 100L, wait(Until(stable = true), 0, 9_000))
    }
}
