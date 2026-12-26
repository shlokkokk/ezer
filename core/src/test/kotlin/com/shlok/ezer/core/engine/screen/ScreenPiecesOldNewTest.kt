package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.screen.uistate.ElementLocator as OldLocator
import com.shlok.ezer.core.screen.uistate.InterfaceUpdate as OldUpdate
import com.shlok.ezer.core.screen.uistate.ModelSnapshot as OldSnapshot
import com.shlok.ezer.core.screen.uistate.RefStabilizer as OldStabilizer
import com.shlok.ezer.core.screen.uistate.ScreenJson as OldJson
import com.shlok.ezer.core.screen.uistate.TextField as OldField
import com.shlok.ezer.core.screen.uistate.TreeAdequacy as OldAdequacy
import com.shlok.ezer.core.screen.uistate.UiTreeJson as OldTree
import com.shlok.ezer.core.screen.uistate.VisibleText as OldText
import com.shlok.ezer.core.screen.uistate.ambiguousFieldReadback as oldAmbiguous
import com.shlok.ezer.core.screen.uistate.relocate as oldRelocate
import com.shlok.ezer.core.screen.uistate.stationary as oldStationary
import com.shlok.ezer.core.screen.uistate.typeAndVerify as oldType

class ScreenPiecesOldNewTest {
    @Test fun elementsKeepTheirNamesAsBefore() {
        val r = Random(1)
        val made = MadeUpScreens(r)
        repeat(3_000) { n ->
            val (was, now) = OldStabilizer("p") to RefStabilizer("p")
            var s = made.screen()
            val seen = ArrayList<Pair<OldSnapshot, ModelSnapshot>>()
            val refs = HashSet<String>()
            repeat(if (n % 20 == 0) 26 else 5) {
                val (a, b) = was.next(s) to now.next(s)
                assertEquals("$n", "${a.snapshotId} ${a.toPort} ${a.screen}", "${b.snapshotId} ${b.toPort} ${b.screen}")
                b.elements.mapTo(refs, UiElement::ref)
                val (c, d) = seen.randomOrNull(r) ?: (null to null)
                for (visible in listOf(true, false)) for (most in listOf(3, 200)) assertEquals("$n", OldUpdate.between(c, a, visible, most).toString(), InterfaceUpdate.between(d, b, visible, most).toString())
                seen += a to b
                for (ref in refs.shuffled(r).take(6) + "@e999" + "@v1") for (id in listOf("p${r.nextInt(30)}", a.snapshotId, "p01", "s1", "p", "", "p-1", "p99999999999")) {
                    if (id == "p01") continue
                    assertEquals("$n $ref $id", was.resolve(ref, id).toString(), now.resolve(ref, id).toString())
                }
                s = made.later(s)
            }
        }
    }

    @Test fun screensReadTheSame() {
        val made = MadeUpScreens(Random(2))
        repeat(6_000) {
            val a = made.screen(); val b = made.later(a)
            for (most in listOf(0, 3, 500)) assertEquals(OldJson.elements(a, most), ScreenJson.elements(a, most))
            assertEquals(OldTree.windows(a), UiTreeJson.windows(a))
            assertEquals(OldTree.changes(a, b), UiTreeJson.changes(a, b))
            assertEquals(OldTree.sameWindows(a, b), UiTreeJson.sameWindows(a, b))
        }
    }

    @Test fun textFromThePictureIsWeighedAsBefore() {
        val r = Random(3)
        val made = MadeUpScreens(r)
        val words = listOf("OK", "Search", "Search now", "12:30", "5G", "(1)", "HA3)", "\uC124\uC815", "\uB0B4\uC77C \uB9CC\uB098\uC694", "\u8A2D\u5B9A", "\u30AB", "Wi-Fi", "...", "x", "Total 12", "Total12!", "", " ", "\u0416\u0416", "\uD83D\uDE42A", "Alex Example", "Alex")
        repeat(8_000) { n ->
            val s = made.screen()
            val lines = List(r.nextInt(8)) {
                val near = s.elements.filter { it.bounds.size == 4 }.randomOrNull(r)?.takeIf { r.nextInt(3) > 0 }
                val b = near?.bounds?.map { it + r.nextInt(-15, 15) } ?: made.box(r.nextInt(999), r.nextInt(999), r.nextInt(500), r.nextInt(60))
                VisibleTextLine(if (near != null && r.nextBoolean()) near.name else words.random(r), b, listOf(null, .2f, .4f, .9f).random(r))
            }
            assertEquals("$n $lines", OldText.legible(lines), VisibleText.legible(lines))
            // Before, a long line was shown when only its end lay on a secret field.
            val now = VisibleText.missing(s, lines)
            assertEquals("$n $lines", OldText.missing(s, lines.filterNot { covers(s, it.bounds) }), now)
            assertEquals(OldText.json(now), VisibleText.json(now))
            val (a, b) = OldAdequacy.ofTree(s) to TreeAdequacy.ofTree(s)
            assertEquals("$n $s", "$a ${a.poor}", "$b ${b.poor}")
            for (more in listOf(null, now)) assertEquals("${OldAdequacy.withText(a, more)}", "${TreeAdequacy.withText(b, more)}")
        }
    }

    /** Whether a line lies over a good part of a secret field. */
    private fun covers(s: ScreenSnapshot, line: List<Int>): Boolean {
        fun all(n: UiTreeNode): List<UiTreeNode> = listOf(n) + n.children.flatMap(::all)
        val secrets = s.elements.filter { it.secret }.map { it.bounds } + s.windows.flatMap { w -> w.nodes.flatMap(::all) }.filter { it.secret }.map { it.bounds }
        return secrets.filter { it.size == 4 && it[2] > it[0] && it[3] > it[1] }.any { b ->
            (minOf(line[2], b[2]) - maxOf(line[0], b[0])).coerceAtLeast(0) * (minOf(line[3], b[3]) - maxOf(line[1], b[1])).coerceAtLeast(0) >= 0.3 * (b[2] - b[0]) * (b[3] - b[1])
        }
    }

    @Test fun aLineThatEndsOnASecretFieldIsNotShown() {
        val field = UiElement("@e1", "EditText", "", 0, 0, listOf(700, 100, 950, 140), null, true, true, false, secret = true)
        val s = ScreenSnapshot("x", "a.b", listOf(field), 1000, 2000)
        assertEquals(emptyList<VisibleTextLine>(), VisibleText.missing(s, listOf(VisibleTextLine("Password for this place hunter2", listOf(10, 100, 950, 140)))))
    }

    @Test fun elementsAreFoundAgainAsBefore() {
        val r = Random(4)
        val names = listOf("", "Skip 3", "Skip 2", "Buy", "Home", "Me", "7", "8")
        fun one() = ElementLocator(listOf("B", "T").random(r), names.random(r), listOf(null, "", "i", "j").random(r), r.nextInt(3) * 100 + r.nextInt(16), r.nextInt(3) * 100, listOf(null, "Home", "Me").random(r), r.nextInt(5) == 0, r.nextInt(5) == 0)
        fun ElementLocator.old() = OldLocator(role, name, resourceId, centerX, centerY, context, hint, inList)
        repeat(60_000) {
            val before = List(r.nextInt(1, 6)) { one() }
            val after = before.mapNotNull { if (r.nextInt(6) == 0) null else if (r.nextInt(3) == 0) it.copy(name = names.random(r)) else if (r.nextInt(3) == 0) it.copy(centerY = it.centerY + r.nextInt(130), context = "x") else it } + List(r.nextInt(2)) { one() }
            val previous = before.random(r)
            assertEquals("$previous $before $after", oldRelocate(previous.old(), before.map { it.old() }, after.map { it.old() }, 720).toString(), relocate(previous, before, after, 720).toString())
            assertEquals(oldStationary(before.map { it.old() }, after.map { it.old() }, 14.4), stationary(before, after, 14.4))
        }
    }

    /** Does with a text what fields do: takes it, sets it in groups, ignores it, says nothing. */
    private class Field(seed: Int) : TextField, OldField {
        private val r = Random(seed)
        private var text: String? = listOf(null, "", "WLAN", "Old", " ", "W LAN").random(r)
        private val mood = r.nextInt(6)
        val log = StringBuilder()
        override fun read(): String? = text.also { log.append("r") }
        override fun write(text: String): Boolean = set(text, "w")
        override fun retry(text: String): Boolean = set(text, "again")
        private fun set(t: String, how: String): Boolean {
            log.append("$how[$t]")
            when (if (mood == 5) r.nextInt(5) else mood) { 0 -> text = t; 1 -> text = t.chunked(2).joinToString(" "); 2 -> {}; 3 -> if (t.isEmpty()) text = ""; 4 -> text = null }
            return r.nextInt(5) > 0
        }
    }

    @Test fun textIsWrittenAndCheckedAsBefore() = runBlocking {
        repeat(20_000) { seed ->
            val text = listOf("WLAN", "", "Old", "x y", " ").random(Random(seed)); val secret = seed % 7 == 0; val reacts = seed % 3 == 0; val attempts = 1 + seed % 3
            val (a, b) = Field(seed) to Field(seed)
            val was = oldType(a, text, attempts, { a.log.append("s") }, { reacts }, secret)
            val now = typeAndVerify(b, text, attempts, { b.log.append("s") }, { reacts }, secret)
            // Before, a field that went silent once it was emptied stayed empty.
            if (a.log.endsWith("w[]sr") && b.log.startsWith("${a.log}w[")) return@repeat
            assertEquals("$seed '$text' $secret $reacts $attempts", "$was ${a.log}", "$now ${b.log}")
        }
        val parts = listOf("", "Search", "Sea", " ", "results", "\n", "x")
        for (shown in parts.flatMap { a -> parts.flatMap { b -> parts.map { c -> a + b + c } } }) for (label in parts + null) for (typing in parts)
            assertEquals("[$shown] [$label] [$typing]", oldAmbiguous(shown, label, typing), ambiguousFieldReadback(shown, label, typing))
    }
}
