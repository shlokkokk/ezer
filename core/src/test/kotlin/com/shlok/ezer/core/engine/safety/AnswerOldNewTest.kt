package com.shlok.ezer.core.engine.safety

import com.shlok.ezer.core.engine.safety.guard.GuardScope as NewScope
import com.shlok.ezer.core.engine.safety.guard.JsSource as NewJs
import com.shlok.ezer.core.engine.safety.guard.OperationGuards as NewGuards
import com.shlok.ezer.core.engine.safety.guard.actionSignature as newSignature
import com.shlok.ezer.core.engine.safety.guard.elementsHash as newHash
import com.shlok.ezer.core.engine.safety.guard.resultFingerprint as newPrint
import com.shlok.ezer.core.engine.safety.verify.AnswerSources as NewSources
import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger as NewLedger
import com.shlok.ezer.core.engine.safety.verify.Grounding as New
import com.shlok.ezer.core.engine.safety.verify.Verifier as NewVerifier
import com.shlok.ezer.core.safety.guard.GuardScope as OldScope
import com.shlok.ezer.core.safety.guard.JsSource as OldJs
import com.shlok.ezer.core.safety.guard.OperationGuards as OldGuards
import com.shlok.ezer.core.safety.guard.actionSignature as oldSignature
import com.shlok.ezer.core.safety.guard.elementsHash as oldHash
import com.shlok.ezer.core.safety.guard.resultFingerprint as oldPrint
import com.shlok.ezer.core.safety.verify.AnswerSources as OldSources
import com.shlok.ezer.core.safety.verify.EvidenceLedger as OldLedger
import com.shlok.ezer.core.safety.verify.Grounding as Old
import com.shlok.ezer.core.safety.verify.Verifier as OldVerifier
import com.shlok.ezer.core.screen.observation.InputHints
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

/** The guards against circles and the check of answers, as they were and as they are, on made-up tasks. */
class AnswerOldNewTest {
    private val today = LocalDate.of(2026, 10, 25)

    private class Diffs {
        val all = LinkedHashMap<String, MutableList<String>>()
        val seen = HashMap<String, Int>()
        fun check(kind: String, old: Any?, new: Any?, what: () -> String) {
            seen.merge("$kind ${old.toString().take(30)}", 1, Int::plus)
            if (old == new) return
            all.getOrPut(kind) { ArrayList() } += "${what()}\n   OLD $old\n   NEW $new"
        }
        fun report() = all.entries.joinToString("\n") { (k, v) -> "${v.size}x $k\n" + v.sortedBy { it.length }.take(3).joinToString("\n") { it.take(1200) } }
        fun assertSame() = assertEquals(report(), 0, all.size)
    }

    private fun Random.pick(list: List<String>) = list[nextInt(list.size)]
    private fun Random.chance(percent: Int) = nextInt(100) < percent

    private val things = ("Pixel 9 Pro|Jetpack Compose basics|Coffee Corner|Kotlin + Jetpack…|…rest of the title|Sam Work|On|Off|Wi-Fi|Total|Delivery|The Great Hall|Galaxy A52s5G|ID X9K2|Samsung|कॉफ़ी|東京タワー|Ünal|Connection|" +
        "in stock|sold out|open until|closed|A|B|5G|4K|C3PO|today|tomorrow|on Friday|yesterday|next Monday").split('|')
    private val values = ("₹499|$128|$1,299.00|₹1,23,456|1,234,567|5.3 million|5300000|2 billion|12.5|3|7|42|150|2026|25-40K|4.5 stars|10 km|10km|2 hours|90 minutes|20%|3rd|#4|No. 5|Step 2|Page 3|2026-10-25|2026/10/26|10/25|10/26|" +
        "October 25, 2026|Oct 26|25 October|12:30|9:05|18:00:30|2026.10.30|v1.2.3|1.2|0.5|100|1000|999|€25|£9.99|50 USD|37°C|5kg|300 rupees|1/2|06/05|2026-10").split('|')
    private val sums = ("3 × 150 = 450|100 + 150 = 250|150 - 42 = 108|₹499 × 3 = ₹1,497|1000 / 150 ≈ 6.67|42 / 150 = 28%|10 km + 150 m = 10.15 km|2 hours + 90 minutes = 3.5 hours|about 5 million|about 1,300|~500|≈ 130|around 1200000|" +
        "128 + 499 = 627|$128 + ₹499 = 627|999 (list) - 42 (coupon) = about 960|150 × 7 = 1,050").split('|')

    private fun Random.line(): String {
        val n = nextInt(1, 5)
        val text = List(n) { if (chance(45)) pick(values) else pick(things) }.joinToString(listOf(" ", " ", ": ", ", ", " · ")[nextInt(5)])
        return if (chance(12)) "${nextInt(1, 12)}. $text" else if (chance(10)) "- $text" else if (chance(6)) "Current app: $text" else text
    }

    private fun Random.screens() = List(nextInt(0, 4)) { List(nextInt(1, 7)) { line() }.joinToString("\n") }

    private fun Random.answer(screens: List<String>, goal: String): String {
        fun piece(): String {
            val read = screens.flatMap { it.lines() }.filter { it.isNotBlank() }
            val from = if (read.isNotEmpty() && chance(65)) pick(read) else if (chance(20)) goal else if (chance(40)) pick(sums) else line()
            val cut = if (chance(40)) from.split(' ').let { w -> val a = nextInt(w.size); w.subList(a, minOf(w.size, a + nextInt(1, 4))).joinToString(" ") } else from
            return when (nextInt(12)) { 0 -> cut.lowercase(); 1 -> cut + "..."; 2 -> "**$cut**"; 3 -> "$cut @e${nextInt(30)}"; 4 -> "$cut[${nextInt(5)}]"; else -> cut }
        }
        fun quoted(s: String) = when (nextInt(7)) { 0 -> "\"$s\""; 1 -> "“$s”"; 2 -> "「$s」"; 3 -> "‘$s’"; else -> s }
        val body = List(nextInt(1, 5)) { i -> (if (chance(20)) "${i + 1}. " else if (chance(15)) "- " else "") + (if (chance(40)) pick(listOf("The latest is ", "It costs ", "There are ", "Price: ", "")) else "") + quoted(piece()) + if (chance(20)) ", " + quoted(piece()) else "" }
        val basis = if (chance(55)) "\n" + pick(listOf("Basis: ", "Evidence: ", "Source(s): ", "**Basis**: ")) + (if (chance(80)) quoted(piece()) else "first item in the list") else ""
        return body.joinToString("\n") + basis
    }

    private fun goal(r: Random) = r.pick(listOf("What is the latest one", "How much is it", "Turn Wi-Fi on", "Buy 3 of them", "What happens tomorrow", "Find Coffee Corner", "Compare 150 and 42", "Is it open on Friday")) + if (r.chance(20)) " " + r.line() else ""

    @Test fun answersAreJudgedTheSame() {
        val d = Diffs()
        repeat(6_000) { seed ->
            val r = Random(seed)
            val screens = r.screens()
            val goal = goal(r)
            val answer = r.answer(screens, goal)
            fun what() = "GOAL $goal\nANSWER $answer\nREAD ${screens.joinToString("\n--\n")}"
            val day = if (r.chance(60)) today else null
            val a = Old.check(goal, answer, screens, day)
            val b = New.check(goal, answer, screens, day)
            d.check("found", a.found, b.found, ::what)
            d.check("claims", a.claims.map { "${it.kind} ${it.text}" }, b.claims.map { "${it.kind} ${it.text}" }, ::what)
            d.check("unmatched", a.unmatched.map { "${it.kind} ${it.text}" }, b.unmatched.map { "${it.kind} ${it.text}" }, ::what)
            d.check("anchored", a.anchored, b.anchored, ::what)
            d.check("located", a.located, b.located, ::what)
            d.check("items", a.items, b.items, ::what)
            d.check("cut", Old.builtOnTruncated(answer, screens), New.builtOnTruncated(answer, screens), ::what)
            d.check("inReads", Old.quoteInReads(answer.lines().first(), screens), New.quoteInReads(answer.lines().first(), screens), ::what)
            screens.firstOrNull()?.let { d.check("hits", Old.hitLines(goal, answer, it, day), New.hitLines(goal, answer, it, day), ::what) }
        }
        for (k in listOf("found true", "found false", "found null", "cut true", "located true")) assertTrue("$k ${d.seen[k]}", (d.seen[k] ?: 0) > 40)
        d.assertSame()
    }

    @Test fun theLedgerKeepsTheSame() {
        val d = Diffs()
        repeat(1_500) { seed ->
            val r = Random(seed)
            val cap = if (r.chance(50)) 400_000 else r.nextInt(50, 400)
            var old = OldLedger(cap)
            var new = NewLedger(cap)
            val log = ArrayList<String>()
            repeat(r.nextInt(1, 9)) {
                when (r.nextInt(12)) {
                    0 -> r.line().let { old.noteTyped(it); new.noteTyped(it); log += "typed $it" }
                    1 -> if (r.chance(40)) { old.noteTakeover(); new.noteTakeover(); log += "takeover" }
                    2 -> { old = old.copy(); new = new.copy() }
                    else -> {
                        val text = List(r.nextInt(1, 6)) { r.line() }.joinToString("\n").let { if (r.chance(4)) it.repeat(80) else it }
                        val o = Observation(
                            ObsKind.entries[r.nextInt(ObsKind.entries.size)], text, place = if (r.chance(60)) Place(PlaceKind.entries[r.nextInt(PlaceKind.entries.size)], r.pick(listOf("shop.example.com", "com.coffee.app", "notes.txt"))) else null,
                            title = if (r.chance(30)) r.pick(things) else null, authored = if (r.chance(15)) text.lines().first() else null,
                            inputs = if (r.chance(35)) InputHints(text.lines().filter { r.chance(40) }, if (r.chance(50)) text.lines().last() else null) else null, step = r.nextInt(9),
                        )
                        log += "add $o"
                        d.check("add", old.add(o)?.toString(), new.add(o)?.toString()) { log.joinToString("\n") }
                    }
                }
            }
            val goal = goal(r)
            val answer = r.answer(old.all.map { it.text }, goal)
            fun what() = log.joinToString("\n") + "\nGOAL $goal\nANSWER $answer"
            d.check("all", old.all.toString(), new.all.toString(), ::what)
            d.check("forAnswer", old.forAnswer(goal, answer).toString(), new.forAnswer(goal, answer).toString(), ::what)
            val media = mapOf(1 to listOf(5), 2 to listOf(6, 7))
            d.check("sources", OldSources.of(old, goal, answer, media).toString(), NewSources.of(new, goal, answer, media).toString(), ::what)
            val since = r.nextInt(6)
            d.check("since", old.readSince(since), new.readSince(since), ::what)
            val budget = r.nextInt(100, 3000)
            d.check("excerpts", OldVerifier.excerpts(goal, answer, old.all, budget, today).toString(), NewVerifier.excerpts(goal, answer, new.all, budget, today).toString(), ::what)
        }
        d.assertSame()
    }

    @Test fun circlesAreNoticedTheSame() {
        val d = Diffs()
        repeat(30_000) { seed ->
            val r = Random(seed)
            val budget = listOf(null, 20, 60, 100, 200)[r.nextInt(5)]
            val old = OldGuards(budget)
            val new = NewGuards(budget)
            val scopes = r.chance(70).let { OldScope(it) to NewScope(it) }
            val log = ArrayList<String>()
            var id = 0
            val worlds = r.nextInt(1, 7)
            val habit = r.nextInt(6)
            repeat(r.nextInt(5, 90)) {
                val what = if (r.chance(70)) habit else r.nextInt(6)
                val (a, b) = when (what) {
                    0 -> { val h = if (r.chance(4)) 100L + it else (if (r.chance(60)) id else r.nextInt(worlds)) % worlds.toLong(); val same = r.chance(5); if (!same) id++; if (r.chance(80)) { old.noteAction(); new.noteAction() }; log += "frame $id $h"; old.frame("f$id", h) to new.frame("f$id", h) }
                    1 -> { val k = r.pick(listOf("no_effect", "no_effect", "no_effect", "changed")); val blind = r.chance(15); if (r.chance(50)) { old.noteAction(); new.noteAction() }; log += "effect $k $blind"; old.effect(k, blind) to new.effect(k, blind) }
                    2 -> { val fresh = r.chance(15); val fp = if (r.chance(60)) r.nextLong(5) else null; val own = r.chance(30); log += "read $fresh $fp $own"
                        if (own) old.read("t", fresh, scopes.first, fp) to new.read("t", fresh, scopes.second, fp) else old.read("t", fresh, fingerprint = fp) to new.read("t", fresh, fingerprint = fp) }
                    3 -> { val c = buildJsonObject { if (r.chance(90)) put("ok", r.chance(15)); if (r.chance(20)) put("recoverable", r.chance(50)); if (r.chance(8)) put("counts_as_failure", r.chance(50)); if (r.chance(50)) put("error", "e$it") }; val n = r.chance(5); log += "result $c $n"; old.result("t", c, n) to new.result("t", c, n) }
                    4 -> { val fp = r.nextLong(4); listOf(old.firstSeen(fp)) to listOf(new.firstSeen(fp)) }
                    else -> { if (r.chance(20)) { old.pageChanged(); new.pageChanged() }; emptyList<Any>() to emptyList<Any>() }
                }
                d.check("step$what", a.toString(), b.toString()) { "budget $budget\n" + log.joinToString("\n") }
                d.check("state", listOf(old.stop, old.unchangedFrames, old.progressVersion).toString(), listOf(new.stop, new.unchangedFrames, new.progressVersion).toString()) { log.joinToString("\n") }
            }
            old.stop?.let { d.seen.merge("stop ${it.code}", 1, Int::plus) }
        }
        for (c in listOf("NoProgress", "SameState", "StateCycle", "ReadLoop", "TooManyFailures")) assertTrue("$c ${d.seen.filterKeys { it.startsWith("stop") }}", (d.seen["stop $c"] ?: 0) > 20)
        d.assertSame()
    }

    @Test fun stepsAndResultsHaveTheSameMark() {
        val d = Diffs()
        val r = Random(5)
        fun value() = if (r.chance(70)) kotlinx.serialization.json.JsonPrimitive(r.nextInt(-20, 1000) + if (r.chance(20)) 0.5 else 0.0) else kotlinx.serialization.json.JsonPrimitive("a${r.nextInt(3)}")
        repeat(50_000) {
            val names = listOf("x", "y", "startX", "startY", "endX", "endY", "reason", "ref", "text", "snapshotId", "guard", "advice", "z").filter { r.chance(55) }.shuffled(r)
            val args = JsonObject(names.associateWith { if (r.chance(6)) JsonObject(mapOf("b" to value(), "a" to value())) else value() })
            d.check("signature", oldSignature("t", args), newSignature("t", args)) { args.toString() }
            d.check("print", oldPrint(args), newPrint(args)) { args.toString() }
            val list = JsonArray(List(r.nextInt(3)) { args })
            d.check("hash", oldHash(list), newHash(list)) { list.toString() }
        }
        assertEquals(oldHash(null), newHash(null))
        d.assertSame()
    }

    @Test fun scriptsAreReadTheSame() {
        val d = Diffs()
        val r = Random(6)
        val parts = ("import|import(|'x'|\"y\"|`a|\${|}|{|(|)|[|]|/|/|/|//|/*|*/|\n|;|=|a|b1|return|of|let|++|--|+|1.5|.5|'|\"|`|\\|\\u0069mport|\\u{69}mport|/g|/[/]import/|'import'|/import/|importer|\$import|await|\u2028| ").split('|')
        repeat(300_000) {
            val code = List(r.nextInt(1, 12)) { r.pick(parts) }.joinToString(if (r.chance(70)) " " else "")
            d.check("import", OldJs.usesImport(code), NewJs.usesImport(code)) { code }
        }
        assertTrue(d.seen.toString(), d.seen.values.min() > 5_000)
        d.assertSame()
    }

    /** What the old one could not read. */
    @Test fun moreWaysOfWritingAreUnderstood() {
        fun new(answer: String, read: String) = New.found("How much is it", answer, listOf(read))
        fun old(answer: String, read: String) = Old.found("How much is it", answer, listOf(read))
        val better = listOf(
            Triple("It is \"₹150000\", 150000 rupees\nBasis: \"Price ₹1.5 lakh\"", "Price ₹1.5 lakh", false),
            Triple("20000000 rupees\nBasis: \"Budget 2 crore\"", "Budget 2 crore", true),
            Triple("₹1,499\nBasis: \"दाम\"", "दाम ₹१,४९९", true),
            Triple("1499 people\nBasis: \"عدد\"", "عدد ١٤٩٩", true),
        )
        for ((answer, read, right) in better) assertEquals(answer, right, new(answer, read))
        assertEquals(false, old(better[1].first, better[1].second))
        assertEquals(false, new("30000000 rupees\nBasis: \"Budget 2 crore\"", "Budget 2 crore"))
        assertEquals(false, new("₹1,498\nBasis: \"दाम\"", "दाम ₹१,४९९"))
    }
}
